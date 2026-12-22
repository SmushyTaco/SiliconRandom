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

package com.smushytaco.siliconrandom.platform;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.NativeLibraryLoadException;
import com.smushytaco.siliconrandom.internal.ffm.PortableFallbackTest;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;

/** Exercises real extraction and linking in a fresh JVM for each temporary directory failure. */
class CpuRetryTest {
    @ParameterizedTest
    @ValueSource(strings = {"missing", "unset", "empty", "whitespace", "invalid"})
    void repairIsExplicitAndDoesNotChangeExistingGenerators(String scenario, @TempDir Path temp)
            throws Exception {
        var root = temp.resolve("repaired");
        PortableFallbackTest.run(
                Probe.class, "--enable-native-access=ALL-UNNAMED", "-Duser.dir=" + temp,
                "-Djava.io.tmpdir=" + temp, "-Dscenario=" + scenario);
        try (var children = Files.list(root)) {
            assertFalse(children.anyMatch(p -> p.getFileName().toString().startsWith("silicon-")));
        }
    }

    static final class Probe {
        @SuppressWarnings("ConstantValue")
        static void main() throws Exception {
            var temp = Path.of(System.getProperty("java.io.tmpdir"));
            var root = temp.resolve("repaired");
            var caps = SiliconRandom.capabilities();
            var cpu = caps.architecture() == Architecture.AARCH64 ? Source.RNDR : Source.RDRAND;
            var partner = cpu == Source.RNDR ? Source.RNDRRS : Source.RDSEED;
            if (caps.retryCpuDiscovery() || Files.exists(root)) throw new AssertionError("Cold retry");
            // Change the property only inside this fork. A NUL is invalid on all targets.
            switch (System.getProperty("scenario")) {
                case "missing" -> System.setProperty("java.io.tmpdir", root.toString());
                case "unset" -> System.clearProperty("java.io.tmpdir");
                case "empty" -> System.setProperty("java.io.tmpdir", "");
                case "whitespace" -> System.setProperty("java.io.tmpdir", "   ");
                case "invalid" -> System.setProperty("java.io.tmpdir", "invalid\0directory");
                default -> throw new AssertionError("Unknown temporary directory scenario");
            }
            if (SiliconRandom.tryCreate(cpu).isPresent()) throw new AssertionError("Unexpected CPU");
            try {
                SiliconRandom.require(cpu);
                throw new AssertionError("Strict selection ignored a staging failure");
            } catch (NativeLibraryLoadException failure) {
                if (!(failure.getCause() instanceof java.io.IOException)) throw failure;
            }
            var original = SiliconRandom.prefer(cpu, Source.JDK);
            var report = original.selectionReport();
            var infos = caps.sources();
            var available = caps.availableSources();
            var hardware = caps.hardwareSources();
            if (original.source() != Source.JDK || !original.usedFallback()
                    || infos.get(cpu).availability() != Availability.NATIVE_IO_FAILED
                    || infos.get(partner).availability() != Availability.NATIVE_IO_FAILED)
                throw new AssertionError(infos);
            if (caps.retryCpuDiscovery() || caps.nativeLibraryLoaded())
                throw new AssertionError("Unexpected success without a temporary directory");

            var failed = caps.sources();
            if (failed == infos || failed.get(cpu) != caps.info(cpu)
                    || failed.get(cpu).availability() != Availability.NATIVE_IO_FAILED)
                throw new AssertionError("Retry retained old diagnostics");
            try (var entries = Files.list(temp)) {
                if (entries.anyMatch(path -> path.getFileName().toString().startsWith("silicon-")))
                    throw new AssertionError("Unexpected helper in the working directory");
            }
            Files.createDirectory(root);
            System.setProperty("java.io.tmpdir", root.toString());
            if (SiliconRandom.tryCreate(cpu).isPresent()
                    || SiliconRandom.prefer(cpu, Source.JDK).source() != Source.JDK)
                throw new AssertionError("Unexpected implicit retry");
            try (var pool = Executors.newFixedThreadPool(8)) {
                var start = new CountDownLatch(1);
                var jobs = new ArrayList<Future<Boolean>>();
                for (int i = 0; i < 16; i++) {
                    jobs.add(pool.submit(() -> {
                        start.await();
                        boolean success = caps.retryCpuDiscovery();
                        // Other workers may see either publication, never a partially built map.
                        var snapshot = caps.sources();
                        boolean pending = snapshot.get(cpu).availability() == Availability.NATIVE_IO_FAILED;
                        if (snapshot.size() != Source.values().length
                                || pending != (snapshot.get(partner).availability() == Availability.NATIVE_IO_FAILED)
                                || (success && pending))
                            throw new AssertionError(snapshot);
                        return success;
                    }));
                }
                start.countDown();
                int loaded = 0;
                for (var job : jobs) if (job.get(15, TimeUnit.SECONDS)) loaded++;
                if (loaded != 1) throw new AssertionError("Successful retries: " + loaded);
            }
            if (!caps.nativeLibraryLoaded() || caps.retryCpuDiscovery())
                throw new AssertionError("A loaded helper must not be replaced");

            for (var source : new Source[] {cpu, partner}) {
                var status = caps.info(source).availability();
                if (status != Availability.AVAILABLE && status != Availability.UNSUPPORTED_CPU)
                    throw new AssertionError(caps.info(source));
                if (caps.sources().get(source) != caps.info(source)
                        || caps.availableSources().contains(source) != source.isAvailable()
                        || caps.hardwareSources().contains(source) != source.isAvailable())
                    throw new AssertionError("Stale view after repair");
                if (infos.get(source).availability() != Availability.NATIVE_IO_FAILED
                        || failed.get(source).availability() != Availability.NATIVE_IO_FAILED
                        || hardware.contains(source) || available.contains(source))
                    throw new AssertionError("Previous snapshot changed");
                var next = SiliconRandom.builder().sources(source, Source.JDK)
                        .startupCheck(StartupCheck.NONE).build();
                if (next.source() != (source.isAvailable() ? source : Source.JDK))
                    throw new AssertionError(next.selectionReport());
            }
            original.nextLong();
            if (original.source() != Source.JDK || original.selectionReport() != report
                    || report.attempts().getFirst().availability() != Availability.NATIVE_IO_FAILED)
                throw new AssertionError("Existing generator changed");
        }
    }
}
