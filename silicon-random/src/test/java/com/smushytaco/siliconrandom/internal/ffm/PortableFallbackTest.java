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

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.NativeLibraryIntegrityException;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.OperatingSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

public class PortableFallbackTest {
    private static final long CLEANUP_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    @Test
    void autoAndFastUseJdkWithoutNativeAccess() throws Exception {
        run(Probe.class, "--limit-modules=java.base");
    }

    @Test
    void unsupportedArchitectureStillPublishesCompleteViews() throws Exception {
        run(UnsupportedProbe.class, "--enable-native-access=ALL-UNNAMED", "-Dos.arch=riscv64");
    }

    @Test
    void jdkAndOsDoNotExtractCpuLibraryWithNativeAccessEnabled(@TempDir Path temp)
            throws Exception {
        run(LazyProbe.class, "--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=" + temp);
    }

    @Test
    void classpathSidecarsCannotOverrideCompiledDigests(@TempDir Path temp) throws Exception {
        var caps = SiliconRandom.capabilities();
        var arch = caps.architecture();
        var os = caps.operatingSystem();
        var target = (os.name() + "-" + arch.name()).toLowerCase(java.util.Locale.ROOT);
        var image = NativeDigests.IMAGES.get(target);
        var file = temp.resolve(NativeImage.ROOT.substring(1)).resolve(image.path());
        Files.createDirectories(file.getParent());
        var checksum = file.resolveSibling(file.getFileName() + ".sha256");
        var damaged = image.load();
        damaged[damaged.length - 1] ^= 1;
        var digest = MessageDigest.getInstance("SHA-256").digest(damaged);
        Files.writeString(checksum, HexFormat.of().formatHex(digest));
        var options = new String[] {"--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=" + temp};
        // A stray sidecar must have no effect on a valid library.
        runWithPrefix(temp + File.pathSeparator, SidecarProbe.class, options);
        // A second copy with a matching sidecar must still fail before extraction.
        Files.write(file, damaged);
        runWithPrefix(temp + File.pathSeparator, IntegrityProbe.class, options);
    }

    static final class SidecarProbe {
        static void main() {
            if (!SiliconRandom.capabilities().nativeLibraryLoaded())
                throw new AssertionError("Stray checksum interfered with native loading");
        }
    }

    static final class IntegrityProbe {
        static void main() throws Exception {
            var caps = SiliconRandom.capabilities();
            var source = caps.architecture() == Architecture.AARCH64 ? Source.RNDR : Source.RDRAND;
            if (caps.nativeLibraryLoaded()
                    || caps.info(source).availability() != Availability.NATIVE_INTEGRITY_FAILED)
                throw new AssertionError(caps.info(source));
            try {
                SiliconRandom.require(source);
                throw new AssertionError("Accepted an unverified helper");
            } catch (NativeLibraryIntegrityException expected) {
                if (!expected.getMessage().contains("SHA-256")) throw expected;
            }
            var rng = SiliconRandom.prefer(source, Source.JDK);
            var first = rng.selectionReport().attempts().getFirst();
            if (rng.source() != Source.JDK || first.availability() != Availability.NATIVE_INTEGRITY_FAILED)
                throw new AssertionError(rng.selectionReport());
            if (hasHelper(Path.of(System.getProperty("java.io.tmpdir"))))
                throw new AssertionError("Found a rejected helper on disk");
        }
    }

    @Test
    void hardwareWorksFromLateHookWithoutInheritingRequestState(@TempDir Path temp)
            throws Exception {
        run(ShutdownProbe.class, "--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=" + temp);
        assertEquals("complete", Files.readString(temp.resolve("late-hook.txt")));
        try (var entries = Files.list(temp)) {
            assertFalse(
                    entries.anyMatch(path -> path.getFileName().toString().startsWith("silicon-")),
                    "Native helper was left in the temporary directory");
        }
    }

    @Test
    void isolatedHardwarePluginsCanUnloadBeforeProcessExit(@TempDir Path temp) throws Exception {
        run(PluginProbe.class, "--enable-native-access=ALL-UNNAMED", "-Xmx96m",
                "-Djava.io.tmpdir=" + temp);
    }

    /** Exercises both exploded Gradle classes and the combined production JAR. */
    static final class PluginProbe {
        static void main() throws Exception {
            var urls = new ArrayList<URL>();
            urls.add(SiliconRandom.class.getProtectionDomain().getCodeSource().getLocation());
            var resources = resourceDirectory();
            if (resources != null) urls.add(resources.toUri().toURL());
            var collected = new ReferenceQueue<ClassLoader>();
            // Keep the weak references themselves alive until the JVM enqueues them.
            var pending = new ArrayList<Reference<? extends ClassLoader>>();
            for (int i = 0; i < 3; i++) pending.add(load(urls.toArray(URL[]::new), collected));
            var temp = Path.of(System.getProperty("java.io.tmpdir"));
            long deadline = System.nanoTime() + CLEANUP_TIMEOUT_NANOS;
            System.gc();
            while (!pending.isEmpty()) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0)
                    throw new AssertionError("Plugin class loaders still pending: " + pending.size());
                // A zero timeout waits forever. Retry the GC hint only if the queue stays quiet.
                var ref = collected.remove(Math.clamp(TimeUnit.NANOSECONDS.toMillis(remaining), 1L, 100L));
                if (ref != null) pending.remove(ref);
                else System.gc();
            }
            // The native cleaner can finish after the loader's weak reference is cleared.
            awaitHelperRemoval(temp, deadline);
        }

        private static WeakReference<ClassLoader> load(URL[] urls, ReferenceQueue<ClassLoader> collected)
                throws Exception {
            try (var plugin = new URLClassLoader(urls, ClassLoader.getPlatformClassLoader())) {
                var api = plugin.loadClass(SiliconRandom.class.getName());
                var caps = api.getMethod("capabilities").invoke(null);
                var type = caps.getClass();
                if (!Boolean.TRUE.equals(type.getMethod("nativeLibraryLoaded").invoke(caps)))
                    throw new AssertionError(type.getMethod("sources").invoke(caps));
                if (!((Set<?>) type.getMethod("hardwareSources").invoke(caps)).isEmpty()) {
                    var rng = api.getMethod("hardware").invoke(null);
                    api.getMethod("nextLong").invoke(rng);
                }
                return new WeakReference<>(plugin, collected);
            }
        }
    }

    private static boolean hasHelper(Path temp) throws Exception {
        try (var entries = Files.list(temp)) {
            return entries.anyMatch(p -> p.getFileName().toString().startsWith("silicon-"));
        }
    }

    /** Waits for helper directories to disappear, even if deletion races watcher registration. */
    private static void awaitHelperRemoval(Path temp, long deadline) throws Exception {
        if (!hasHelper(temp)) return;
        try (var watcher = temp.getFileSystem().newWatchService()) {
            temp.register(watcher, StandardWatchEventKinds.ENTRY_DELETE);
            while (hasHelper(temp)) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0) break;
                var key = watcher.poll(remaining, TimeUnit.NANOSECONDS);
                if (key == null) break;
                // Events only signal a rescan, including unrelated deletions and overflow.
                key.pollEvents();
                if (!key.reset()) break;
            }
        }
        if (hasHelper(temp)) throw new AssertionError("Native helper still present in " + temp);
    }

    static final class ShutdownProbe {
        static void main() {
            // Detect inheritance synchronously without relying on garbage collection timing.
            var context =
                    new InheritableThreadLocal<>() {
                        @Override
                        protected Object childValue(Object parent) {
                            if (StackWalker.getInstance()
                                    .walk(stack ->
                                            stack.anyMatch(frame ->
                                                    frame.getClassName()
                                                            .startsWith(
                                                                    WindowsBinding.class
                                                                            .getName())
                                                            && (frame.getMethodName()
                                                            .equals("register")
                                                            || frame.getMethodName()
                                                            .equals("loadCpu"))))) {
                                throw new AssertionError(
                                        "Native cleanup thread inherited caller context");
                            }
                            return parent;
                        }
                    };
            context.set(new Object());
            var caps = SiliconRandom.capabilities();
            try {
                if (!caps.nativeLibraryLoaded()) throw new AssertionError(caps.sources());
            } finally {
                context.remove();
            }
            var rng = caps.hardwareSources().isEmpty() ? null : SiliconRandom.hardware();
            var marker = Path.of(System.getProperty("java.io.tmpdir"), "late-hook.txt");
            Runtime.getRuntime()
                    .addShutdownHook(
                            Thread.ofPlatform()
                                    .unstarted(() -> {
                                        try {
                                            if (rng != null) lateFill(rng, marker.getParent());
                                            Files.writeString(marker, "complete");
                                        } catch (Exception failure) {
                                            throw new AssertionError(failure);
                                        }
                                    }));
        }

        private static void lateFill(SiliconRandom rng, Path temp) throws Exception {
            boolean windows = SiliconRandom.capabilities().operatingSystem() == OperatingSystem.WINDOWS;
            if (windows) awaitHelperRemoval(temp, System.nanoTime() + CLEANUP_TIMEOUT_NANOS);
            try (var watcher = windows ? temp.getFileSystem().newWatchService() : null) {
                if (watcher != null) temp.register(watcher, StandardWatchEventKinds.ENTRY_CREATE);
                // Force at least two native batches even when the preferred source never stalls.
                var report = rng.generate(new byte[65537]);
                if (report.bytesBySource().keySet().stream().anyMatch(s -> !s.isHardware()))
                    throw new AssertionError("Unexpected source at shutdown");
                if (watcher == null) return;
                int created = 0;
                var key = watcher.poll(2, TimeUnit.SECONDS);
                while (key != null) {
                    for (var event : key.pollEvents()) {
                        if (event.context() instanceof Path name
                                && name.toString().startsWith("silicon-")) created += event.count();
                    }
                    key.reset();
                    key = watcher.poll(100, TimeUnit.MILLISECONDS);
                }
                if (created != 1 || hasHelper(temp))
                    throw new AssertionError("Expected a single temporary DLL, got " + created);
            }
        }
    }

    /** Gradle separates classes and resources. Packaged runs use the core JAR for both. */
    private static Path resourceDirectory() throws Exception {
        var root = SiliconRandom.class.getResource(NativeImage.ROOT);
        if (root == null || !root.getProtocol().equals("file")) return null;
        var directory = Path.of(root.toURI());
        for (var _ : Path.of(NativeImage.ROOT.substring(1))) directory = directory.getParent();
        return directory;
    }

    /**
     * Launches an isolated probe with the packaged classes and optional JVM arguments.
     *
     * @param entry probe main class
     * @param options VM arguments
     * @throws Exception if the child cannot be launched or observed
     */
    public static void run(Class<?> entry, String... options) throws Exception {
        runWithPrefix("", entry, options);
    }

    private static void runWithPrefix(String prefix, Class<?> entry, String... options) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var classpath = location(Probe.class) + File.pathSeparator + location(SiliconRandom.class);
        var resources = resourceDirectory();
        if (resources != null) classpath += File.pathSeparator + resources;
        var builder = new ProcessBuilder(java.toString());
        builder.command().addAll(List.of(options));
        builder.command().addAll(List.of("-cp", prefix + classpath, entry.getName()));
        builder.environment()
                .keySet()
                .removeAll(Set.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"));
        var process = builder.redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Fallback probe timed out");
            var output =
                    new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertEquals(0, process.exitValue(), output);
        } finally {
            process.destroyForcibly();
        }
    }

    private static Path location(Class<?> type) throws java.net.URISyntaxException {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    static final class LazyProbe {
        static void main() throws Exception {
            SiliconRandom.jdk().generate(new byte[32]);
            SiliconRandom.os().nextLong();
            try (var children = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
                if (children.anyMatch(path -> path.getFileName().toString().startsWith("silicon-")))
                    throw new AssertionError("CPU library initialized unnecessarily");
            }
        }
    }

    static final class UnsupportedProbe {
        static void main() {
            var caps = SiliconRandom.capabilities();
            var hardware = caps.hardwareSources();
            var info = caps.sources();
            if (!hardware.isEmpty() || hardware != caps.hardwareSources() || info != caps.sources()
                    || !caps.availableSources().equals(Set.of(Source.JDK)))
                throw new AssertionError(info);
            for (var source : Source.values()) {
                if (source.requiresNativeAccess()
                        && info.get(source).availability() != Availability.UNSUPPORTED_ARCHITECTURE)
                    throw new AssertionError(info.get(source));
            }
        }
    }

    static final class Probe {
        static void main() {
            var caps = SiliconRandom.capabilities();
            if (caps.nativeAccessEnabled()) {
                throw new AssertionError("Unexpected native access in child JVM");
            }
            if (caps.retryCpuDiscovery())
                throw new AssertionError("Retry cannot enable native access");
            if (SiliconRandom.tryCreate(Source.OS).isPresent()
                    || SiliconRandom.tryCreate(Source.JDK).isEmpty())
                throw new AssertionError("Optional selection ignored native access permissions");
            var info = caps.sources();
            if (!caps.hardwareSources().isEmpty() || !caps.availableSources().equals(Set.of(Source.JDK))
                    || info != caps.sources())
                throw new AssertionError(caps.sources());
            for (var generator : java.util.List.of(SiliconRandom.auto(), SiliconRandom.fast())) {
                if (generator.source() != Source.JDK) {
                    throw new AssertionError("Expected JDK fallback, got " + generator.source());
                }
                generator.nextLong();
            }
        }
    }
}
