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
import com.smushytaco.siliconrandom.exception.NativeLibraryLoadException;
import com.smushytaco.siliconrandom.exception.NoAvailableSourceException;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.FailureReason;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.*;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipException;

/** Each discovery runs in an isolated JVM with its own extraction directory. */
class NativeDiscoveryTest {
    @ParameterizedTest
    @CsvSource({
        "missing, NATIVE_LIBRARY_MISSING",
        "archive, NATIVE_INTEGRITY_FAILED",
        "eof, NATIVE_INTEGRITY_FAILED",
        "io, NATIVE_IO_FAILED",
        "interrupted, NATIVE_IO_FAILED"
    })
    void discoveryPreservesCauseAndOnlyUsesPermittedAlternatives(
            String scenario, Availability expected, @TempDir Path temp) throws Exception {
        PortableFallbackTest.run(
                Probe.class,
                "--enable-native-access=ALL-UNNAMED",
                "-Djava.io.tmpdir=" + temp,
                "-Dscenario=" + scenario,
                "-Dexpected=" + expected.name());
    }

    /** Loads the real API and the assertions together so only the resource stream is replaced. */
    public static final class Probe {
        static void main() throws Exception {
            var scenario = System.getProperty("scenario");
            IOException problem =
                    switch (scenario) {
                        case "missing" -> new FileNotFoundException();
                        case "archive" -> new ZipException("damaged entry");
                        case "eof" -> new EOFException("truncated entry");
                        case "interrupted" -> new InterruptedIOException("interrupted read");
                        case "io" -> new IOException("unreadable entry");
                        default -> throw new AssertionError(scenario);
                    };
            var reads = new AtomicInteger();
            var duringRetry = new AtomicReference<Runnable>();
            var core = SiliconRandom.class.getProtectionDomain().getCodeSource().getLocation();
            var tests = Probe.class.getProtectionDomain().getCodeSource().getLocation();
            try (var loader =
                    new URLClassLoader(new URL[] {core, tests}, ClassLoader.getPlatformClassLoader()) {
                        @Override
                        public InputStream getResourceAsStream(String name) {
                            if (!name.startsWith(NativeImage.ROOT.substring(1)))
                                return super.getResourceAsStream(name);
                            if (reads.incrementAndGet() > 1) {
                                // A retry must revalidate the image and reject this truncated stream.
                                duringRetry.get().run();
                                return InputStream.nullInputStream();
                            }
                            if (problem instanceof FileNotFoundException) return null;
                            return new InputStream() {
                                @Override
                                public int read() throws IOException {
                                    throw problem;
                                }
                            };
                        }
                    }) {
                loader.loadClass(Probe.class.getName())
                        .getMethod("verify", IOException.class, AtomicReference.class)
                        .invoke(null, problem, duringRetry);
                int expectedReads = System.getProperty("expected").equals("NATIVE_IO_FAILED") ? 2 : 1;
                if (reads.get() != expectedReads) throw new AssertionError("Reads: " + reads.get());
            }
        }

        /** Runs inside the isolated class loader with the original stream exception. */
        @SuppressWarnings("unused")
        public static void verify(IOException problem, AtomicReference<Runnable> duringRetry)
                throws Exception {
            var expected = Availability.valueOf(System.getProperty("expected"));
            var reason = switch (problem) {
                case FileNotFoundException _ -> FailureReason.NATIVE_LIBRARY_MISSING;
                case ZipException _, EOFException _ -> FailureReason.NATIVE_ARCHIVE_CORRUPT;
                default -> FailureReason.NATIVE_IO_FAILED;
            };
            var caps = SiliconRandom.capabilities();
            var cpu = caps.architecture() == Architecture.AARCH64 ? Source.RNDR : Source.RDRAND;
            if (cpu.info().failureReason().orElseThrow() != reason
                    || cpu.info().retryable() != (expected == Availability.NATIVE_IO_FAILED)
                    || cpu.info().integrityFailure() != (expected == Availability.NATIVE_INTEGRITY_FAILED)
                    || cpu.info().availability() != expected || caps.nativeLibraryLoaded())
                throw new AssertionError(cpu.info());
            try {
                SiliconRandom.require(cpu);
                throw new AssertionError("Accepted an unreadable helper");
            } catch (NativeLibraryLoadException failure) {
                var type = expected == Availability.NATIVE_INTEGRITY_FAILED
                        ? NativeLibraryIntegrityException.class
                        : NativeLibraryLoadException.class;
                if (failure.getClass() != type || failure.failureReason() != reason
                        || !failure.failure().equals(cpu.info().failure().orElseThrow())) throw failure;
                if (problem instanceof FileNotFoundException) {
                    if (!(failure.getCause() instanceof FileNotFoundException)) throw failure;
                } else if (failure.getCause() != problem) throw failure;
            }
            var partner = cpu == Source.RNDR ? Source.RNDRRS : Source.RDSEED;
            try {
                SiliconRandom.prefer(cpu, partner);
                throw new AssertionError("Expected both CPU candidates to fail");
            } catch (NoAvailableSourceException total) {
                var errors = total.getSuppressed();
                if (total.failureReason() != FailureReason.NO_AVAILABLE_SOURCE || errors.length != 2
                        || total.hasIntegrityFailure() != (expected == Availability.NATIVE_INTEGRITY_FAILED)
                        || total.hasRetryableFailure() != (expected == Availability.NATIVE_IO_FAILED))
                    throw total;
                for (int i = 0; i < errors.length; i++) {
                    if (!(errors[i] instanceof NativeLibraryLoadException failure)
                            || failure.failureReason() != reason
                            || failure.source() != (i == 0 ? cpu : partner)
                            || (failure instanceof NativeLibraryIntegrityException)
                                    != (expected == Availability.NATIVE_INTEGRITY_FAILED))
                        throw total;
                    if (problem instanceof FileNotFoundException) {
                        if (!(failure.getCause() instanceof FileNotFoundException)) throw total;
                    } else if (failure.getCause() != problem) throw total;
                }
            }
            var rng = SiliconRandom.prefer(cpu, Source.JDK);
            var first = rng.selectionReport().attempts().getFirst();
            if (!first.failure().equals(cpu.info().failure()) || first.retryable() != cpu.info().retryable()
                    || rng.source() != Source.JDK || first.source() != cpu || first.availability() != expected)
                throw new AssertionError(rng.selectionReport());
            var priorSnapshot = caps.sources();
            var priorHardware = caps.hardwareSources();
            var priorAvailable = caps.availableSources();
            duringRetry.set(() -> {
                if (caps.retryCpuDiscovery() || cpu.info().availability() != expected)
                    throw new AssertionError("Reentrant retry changed pending discovery");
                var observer = new FutureTask<>(() -> {
                    var during = caps.sources();
                    return during == priorSnapshot && priorHardware == caps.hardwareSources()
                            && priorAvailable == caps.availableSources() && !caps.retryCpuDiscovery()
                            && !caps.nativeLibraryLoaded()
                            && SiliconRandom.prefer(cpu, Source.JDK).source() == Source.JDK;
                });
                Thread.ofPlatform().daemon().start(observer);
                try {
                    if (!observer.get(5, TimeUnit.SECONDS))
                        throw new AssertionError("Inconsistent snapshot during retry");
                } catch (Exception failure) {
                    throw new AssertionError("Concurrent lookup during retry failed", failure);
                }
            });
            if (caps.retryCpuDiscovery() || caps.retryCpuDiscovery())
                throw new AssertionError("Accepted an invalid image");
            var result = expected == Availability.NATIVE_IO_FAILED
                    ? Availability.NATIVE_INTEGRITY_FAILED : expected;
            var after = expected == Availability.NATIVE_IO_FAILED ? FailureReason.NATIVE_SIZE_MISMATCH : reason;
            if (cpu.info().failureReason().orElseThrow() != after || cpu.info().retryable()
                    || first.failureReason().orElseThrow() != reason
                    || cpu.info().availability() != result || partner.info().availability() != result
                    || caps.sources().get(cpu).availability() != result
                    || caps.sources().get(partner).availability() != result
                    || priorSnapshot.get(cpu).availability() != expected
                    || priorSnapshot.get(partner).availability() != expected
                    || caps.nativeLibraryLoaded()
                    || rng.selectionReport().attempts().getFirst().availability() != expected)
                throw new AssertionError(cpu.info());
            try (var children = Files.list(Path.of(System.getProperty("java.io.tmpdir")))) {
                if (children.anyMatch(path -> path.getFileName().toString().startsWith("silicon-")))
                    throw new AssertionError("Rejected helper left an extraction directory");
            }
        }
    }
}
