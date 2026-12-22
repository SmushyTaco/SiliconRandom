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

import java.io.File;
import java.lang.foreign.Arena;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.ref.Cleaner;
import java.lang.ref.WeakReference;
import java.nio.file.Path;

import static java.lang.invoke.MethodHandles.*;
import static java.lang.invoke.MethodType.methodType;

/**
 * Unloadable Windows bindings. Neither a JVM shutdown hook nor a cleaner action can use a
 * lambda defined by a plugin, even if it captures only a weak reference. The lambda class
 * itself would retain that loader. These adapters bind only java.base methods and objects.
 */
final class WindowsCleanup {
    private static final Cleaner CLEANER = Cleaner.create();

    private WindowsCleanup() {}

    /** Builds a loader-neutral runnable for a no-argument JDK operation. */
    private static Runnable action(MethodHandle operation) {
        return MethodHandleProxies.asInterfaceInstance(Runnable.class, operation);
    }

    /** Closes an idle arena before deleting the DLL and its private directory. */
    private static MethodHandle release(Arena arena, Path path) throws ReflectiveOperationException {
        var lookup = publicLookup();
        var close = lookup.findVirtual(Arena.class, "close", methodType(void.class)).bindTo(arena);
        var delete = lookup.findVirtual(File.class, "delete", methodType(boolean.class))
                .asType(methodType(void.class, File.class));
        return foldArguments(delete.bindTo(path.getParent().toFile()),
                foldArguments(delete.bindTo(path.toFile()), close));
    }

    /**
     * Runs the normal bounded drain at shutdown when the binding is live, or releases its
     * resources directly if the plugin became unreachable before the cleaner ran.
     */
    static void register(Runnable binding, Arena arena, Path path)
            throws ReflectiveOperationException {
        var lookup = publicLookup();
        var release = release(arena, path);
        // Equivalent to requireNonNullElse(weak.get(), releaseAction).run().
        var weak = new WeakReference<>(binding);
        var get = lookup.findVirtual(WeakReference.class, "get", methodType(Object.class))
                .bindTo(weak);
        var choose = lookup.findStatic(java.util.Objects.class, "requireNonNullElse",
                methodType(Object.class, Object.class, Object.class));
        var target = filterReturnValue(get, insertArguments(choose, 1, action(release)))
                .asType(methodType(Runnable.class));
        var run = lookup.findVirtual(Runnable.class, "run", methodType(void.class));
        Thread hook = Thread.ofPlatform()
                .inheritInheritableThreadLocals(false)
                .name("silicon-random-unload")
                .unstarted(action(foldArguments(run, target)));
        hook.setContextClassLoader(null);
        var runtime = Runtime.getRuntime();
        var remove = lookup.findVirtual(Runtime.class, "removeShutdownHook",
                methodType(boolean.class, Thread.class)).bindTo(runtime).bindTo(hook);
        // Cleaner equivalent: if (runtime.removeShutdownHook(hook)) release().
        // Once shutdown starts, the hook owns cleanup. The cleaner must not close twice.
        var detach = catchException(remove, IllegalStateException.class,
                dropArguments(constant(boolean.class, false), 0, IllegalStateException.class));
        var cleanup = action(guardWithTest(detach, release, empty(methodType(void.class))));
        runtime.addShutdownHook(hook);
        CLEANER.register(binding, cleanup);
    }
}
