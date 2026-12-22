/*
 * Copyright 2026 Nikan Radan
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.smushytaco.siliconrandom.internal.ffm;

import com.smushytaco.siliconrandom.internal.FillScope;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.platform.OperatingSystem;
import org.jspecify.annotations.Nullable;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.ref.Reference;
import java.nio.file.Path;

/** Drains active calls before unloading the DLL and handles requests from late shutdown hooks. */
final class WindowsBinding implements Runnable {
    final Arena lifetime = Arena.ofShared();
    private final byte[] image;
    private final Path path;
    private final ThreadLocal<@Nullable LateFill> late = new ThreadLocal<>();
    private volatile boolean stopping;

    WindowsBinding(byte[] image, Path path) {
        this.image = image;
        this.path = path;
    }

    void register() throws ReflectiveOperationException {
        try {
            if (NativeAccess.class.getClassLoader() != ClassLoader.getSystemClassLoader()) {
                WindowsCleanup.register(this, lifetime, path);
                return;
            }
            Thread hook =
                    Thread.ofPlatform()
                            .inheritInheritableThreadLocals(false)
                            .name("silicon-random-unload")
                            .unstarted(this);
            Runtime.getRuntime().addShutdownHook(hook);
        } catch (IllegalStateException _) {
            // The first CPU request was itself made by a shutdown hook.
            run();
        }
    }

    @Override
    public void run() {
        stopping = true;
        // The shared arena refuses to close during an active downcall. No new calls
        // use it once stopping is visible. Never let cleanup hang JVM shutdown.
        long start = System.nanoTime();
        do {
            try {
                lifetime.close();
                NativeFiles.removeExtracted(path);
                return;
            } catch (IllegalStateException _) {
                if (!lifetime.scope().isAlive()) return;
                java.util.concurrent.locks.LockSupport.parkNanos(100_000L);
            }
        } while (System.nanoTime() - start < 2_000_000_000L);
        NativeFiles.deferRemoval(path);
    }

    @SuppressWarnings("resource")
    int read(MethodHandle fill, int mask, MemorySegment output, int length) throws Throwable {
        if (!stopping) {
            try {
                return (int) fill.invokeExact(mask, output, length);
            } catch (IllegalStateException closed) {
                if (!stopping || !output.scope().isAlive()) throw closed;
            } finally {
                Reference.reachabilityFence(this);
            }
        }
        var current = late.get();
        // Shutdown can start halfway through an ordinary request. Its scope still
        // closes this lazily created copy, even if the next read or a listener fails.
        if (current == null) current = new LateFill();
        return current.read(mask, output, length);
    }

    /** One verified image per late fill, shared by both instructions and all retries. */
    private final class LateFill implements FillScope {
        private final @Nullable LateFill previous = late.get();
        private final Arena arena = Arena.ofConfined();
        private @Nullable Path copy;
        private @Nullable MethodHandle handle;

        LateFill() {
            late.set(this);
        }

        int read(int mask, MemorySegment output, int length) throws Throwable {
            if (handle == null) {
                // Keep the original temporary root even if a shutdown hook changes properties.
                copy = NativeFiles.extract(path.getParent().getParent(), OperatingSystem.WINDOWS, image);
                handle = NativeAccess.fillHandle(SymbolLookup.libraryLookup(copy, arena));
            }
            return (int) handle.invokeExact(mask, output, length);
        }

        @Override
        public void close() {
            if (previous == null) late.remove();
            else late.set(previous);
            try {
                arena.close();
            } finally {
                if (copy != null) NativeFiles.removeExtracted(copy);
            }
        }
    }

    /** Shares the binding across readers for both CPU instructions. */
    Reader reader(MethodHandle fill, int mask) {
        return new WindowsReader(this, fill, mask);
    }

    /** A normal request uses the shared binding without allocating a scope. */
    private record WindowsReader(WindowsBinding binding, MethodHandle fill, int mask)
            implements Reader, FillScope {
        @Override
        public int read(MemorySegment output, int length) throws Throwable {
            return binding.read(fill, mask, output, length);
        }

        @Override
        public FillScope beginFill() {
            return binding.stopping ? binding.new LateFill() : this;
        }

        @Override
        public void close() {
            if (binding.stopping) {
                var current = binding.late.get();
                if (current != null) current.close();
                else binding.late.remove();
            }
        }
    }
}
