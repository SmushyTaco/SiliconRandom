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

import com.smushytaco.siliconrandom.Capabilities;
import com.smushytaco.siliconrandom.Hardware;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.SourceUnavailableException;
import com.smushytaco.siliconrandom.exception.UnsupportedInstructionException;
import com.smushytaco.siliconrandom.internal.Discovery;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.OperatingSystem;
import com.smushytaco.siliconrandom.platform.SourceInfo;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Exercises recursive resource callbacks and competing hardware lookups during first CPU discovery in an isolated JVM. */
class CpuReentryTest {
    @ParameterizedTest
    @ValueSource(strings = {
        "valid", "truncated", "aborted", "hardware", "competing", "coldBackends", "warmBackends"
    })
    void onlyTheOuterLoadPublishesResults(String scenario, @TempDir Path temp) throws Exception {
        PortableFallbackTest.run(
                Probe.class,
                "--enable-native-access=ALL-UNNAMED",
                "-Djava.io.tmpdir=" + temp,
                "-Dscenario=" + scenario);
    }

    /** Loads the probe alongside the core so callbacks query the instance doing the lookup. */
    public static final class Probe {
        private Probe() {}

        static void main() throws Exception {
            var scenario = System.getProperty("scenario");
            var reads = new AtomicInteger();
            var probeReads = new AtomicInteger();
            var callback = new AtomicReference<Runnable>();
            var core = SiliconRandom.class.getProtectionDomain().getCodeSource().getLocation();
            var tests = Probe.class.getProtectionDomain().getCodeSource().getLocation();
            try (var loader =
                    new URLClassLoader(new URL[] {core, tests}, ClassLoader.getPlatformClassLoader()) {
                        @Override
                        public InputStream getResourceAsStream(String name) {
                            if (!name.startsWith(NativeImage.ROOT.substring(1)))
                                return super.getResourceAsStream(name);
                            if (name.endsWith("/silicon-probe.exe")) {
                                probeReads.incrementAndGet();
                                return Probe.class.getResourceAsStream("/" + name);
                            }
                            if (reads.incrementAndGet() == 1) {
                                callback.get().run();
                                if (scenario.equals("truncated")) return InputStream.nullInputStream();
                                if (scenario.equals("aborted")) throw new AssertionError("abort load");
                            }
                            // The parent JVM classpath also includes Gradle's resources directory.
                            return Probe.class.getResourceAsStream("/" + name);
                        }
                    }) {
                loader.loadClass(Probe.class.getName())
                        .getMethod("verify", AtomicReference.class, String.class)
                        .invoke(null, callback, scenario);
                int expected = scenario.equals("aborted") ? 2 : 1;
                if (reads.get() != expected) throw new AssertionError("Resource reads: " + reads.get());
                var caps = SiliconRandom.capabilities();
                boolean needsProbe = caps.operatingSystem() == OperatingSystem.WINDOWS
                        && caps.architecture() == Architecture.AARCH64 && !scenario.equals("truncated");
                if (probeReads.get() != (needsProbe ? 1 : 0))
                    throw new AssertionError("Probe reads: " + probeReads.get());
            }
        }

        /**
         * Checks provisional snapshots, strict selection and the final result in the child loader.
         *
         * @param callback hook called while obtaining the first resource
         * @param scenario resource outcome or hardware access pattern to exercise
         * @throws Exception if a competing read fails or times out
         */
        @SuppressWarnings("unused")
        public static void verify(AtomicReference<Runnable> callback, String scenario) throws Exception {
            var caps = SiliconRandom.capabilities();
            boolean arm = caps.architecture() == Architecture.AARCH64;
            var cpu = arm ? Source.RNDR : Source.RDRAND;
            if (scenario.equals("coldBackends") || scenario.equals("warmBackends")) {
                verifyIndependentBackends(callback, caps, scenario.equals("warmBackends"));
                return;
            }
            if (scenario.equals("hardware") || scenario.equals("competing")) {
                verifyHardware(callback, caps, cpu, scenario.equals("competing"));
                return;
            }
            var partner = arm ? Source.RNDRRS : Source.RDSEED;
            var snapshot = new AtomicReference<Map<Source, SourceInfo>>();
            callback.set(() -> {
                if (caps.nativeLibraryLoaded() || caps.retryCpuDiscovery() || caps.available(cpu)
                        || !caps.hardwareSources().isEmpty() || caps.availableSources().contains(partner))
                    throw new AssertionError("Nested discovery published capabilities");
                snapshot.set(caps.sources());
                if (snapshot.get().size() != Source.values().length
                        || snapshot.get().get(partner).availability() != Availability.UNKNOWN
                        || cpu.info().availability() != Availability.UNKNOWN)
                    throw new AssertionError(snapshot.get());
                try {
                    SiliconRandom.require(cpu);
                    throw new AssertionError("Pending CPU accepted");
                } catch (SourceUnavailableException expected) {
                    if (expected.source() != cpu || !expected.getMessage().contains("in progress"))
                        throw expected;
                }
                var fallback = SiliconRandom.prefer(cpu, Source.JDK);
                if (fallback.source() != Source.JDK
                        || fallback.selectionReport().attempts().getFirst().availability()
                                != Availability.UNKNOWN)
                    throw new AssertionError(fallback.selectionReport());
            });
            if (scenario.equals("aborted")) {
                try {
                    caps.nativeLibraryLoaded();
                    throw new AssertionError("Lost loader error");
                } catch (AssertionError error) {
                    if (!"abort load".equals(error.getMessage())) throw error;
                }
            }
            boolean valid = !scenario.equals("truncated");
            if (caps.nativeLibraryLoaded() != valid || caps.retryCpuDiscovery())
                throw new AssertionError(caps.sources());
            for (var source : new Source[] {cpu, partner}) {
                var status = caps.info(source).availability();
                if (valid ? status != Availability.AVAILABLE && status != Availability.UNSUPPORTED_CPU
                        : status != Availability.NATIVE_INTEGRITY_FAILED)
                    throw new AssertionError(caps.info(source));
                if (caps.sources().get(source).availability() != status
                        || caps.availableSources().contains(source) != (status == Availability.AVAILABLE)
                        || caps.hardwareSources().contains(source) != (status == Availability.AVAILABLE))
                    throw new AssertionError("Pending discovery escaped into the final snapshot");
                if (snapshot.get().get(source).availability() != Availability.UNKNOWN)
                    throw new AssertionError("Snapshot changed");
            }
        }

        @SuppressWarnings("ExpressionComparedToItself")
        private static void verifyIndependentBackends(
                AtomicReference<Runnable> callback, Capabilities caps, boolean warm) {
            if (warm) {
                SiliconRandom.jdk().nextLong();
                SiliconRandom.os().nextLong();
            }
            callback.set(() -> {
                // This worker must finish before the loader can supply the CPU resource.
                var independent = new FutureTask<>(() -> {
                    if (caps.retryCpuDiscovery()) throw new AssertionError("Retried a pending load");
                    var first = SiliconRandom.jdk();
                    first.nextLong();
                    SiliconRandom.os().nextLong();
                    if (!caps.available(Source.OS) || !caps.info(Source.JDK).available()
                            || Discovery.current().reader(Source.JDK) == Discovery.current().reader(Source.JDK))
                        throw new AssertionError("Independent reader discovery failed");
                    return Discovery.current().reader(Source.OS);
                });
                Thread.ofPlatform().daemon().start(independent);
                try {
                    if (independent.get(5, TimeUnit.SECONDS) != Discovery.current().reader(Source.OS))
                        throw new AssertionError("OS reader was not shared");
                } catch (Exception failure) {
                    throw new AssertionError("Independent access during CPU lookup failed", failure);
                }
            });
            if (!caps.nativeLibraryLoaded() || !caps.availableSources().contains(Source.OS)
                    || !caps.sources().get(Source.JDK).available())
                throw new AssertionError(caps.sources());
        }

        private static void verifyHardware(
                AtomicReference<Runnable> callback, Capabilities caps, Source cpu, boolean competing)
                throws Exception {
            var other = new FutureTask<>(() -> tryHardware(cpu));
            callback.set(() -> {
                if (competing) {
                    var worker = Thread.ofPlatform().daemon().start(other);
                    // Wait only for contention. Joining here would itself prevent discovery.
                    awaitDiscoveryWaiter(worker);
                }
                try {
                    if (cpu == Source.RNDR) Hardware.rndr();
                    else Hardware.rdrand();
                    throw new AssertionError("Recursive hardware read returned a word");
                } catch (SourceUnavailableException pending) {
                    if (pending.source() != cpu || cpu.info().availability() != Availability.UNKNOWN)
                        throw pending;
                }
            });

            // Start with the map lookup on one path and the discovery monitor on the other.
            boolean supported;
            if (competing) {
                caps.nativeLibraryLoaded();
                supported = other.get(5, TimeUnit.SECONDS);
            } else {
                supported = tryHardware(cpu);
            }
            var expected = supported ? Availability.AVAILABLE : Availability.UNSUPPORTED_CPU;
            if (!caps.nativeLibraryLoaded() || cpu.info().availability() != expected
                    || tryHardware(cpu) != supported)
                throw new AssertionError(cpu.info());
        }

        private static boolean tryHardware(Source cpu) {
            try {
                if (cpu == Source.RNDR) Hardware.tryRndr();
                else Hardware.tryRdrand();
                // An empty single attempt still means the instruction was supported.
                return true;
            } catch (UnsupportedInstructionException unsupported) {
                if (unsupported.source() != cpu) throw unsupported;
                return false;
            }
        }

        private static void awaitDiscoveryWaiter(Thread worker) {
            var threads = ManagementFactory.getThreadMXBean();
            long start = System.nanoTime();
            while (System.nanoTime() - start < TimeUnit.SECONDS.toNanos(5)) {
                var info = threads.getThreadInfo(worker.threadId());
                if (info == null) throw new AssertionError("Hardware worker exited before discovery");
                if (info.getThreadState() == Thread.State.BLOCKED
                        && info.getLockOwnerId() == Thread.currentThread().threadId()
                        && info.getLockInfo().getClassName().equals(Discovery.class.getName()))
                    return;
                LockSupport.parkNanos(1_000_000L);
            }
            throw new AssertionError("Hardware worker did not reach the discovery monitor");
        }
    }
}
