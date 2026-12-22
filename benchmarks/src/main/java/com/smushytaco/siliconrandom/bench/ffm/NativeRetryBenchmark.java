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

package com.smushytaco.siliconrandom.bench.ffm;

import com.smushytaco.siliconrandom.Capabilities;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import org.openjdk.jmh.annotations.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/**
 * Measures one successful CPU discovery retry per fresh JVM. The initial I/O failure and
 * restoration of the temporary root happen outside the measurement. Requires native access.
 */
@State(Scope.Benchmark)
@Fork(value = 5, jvmArgsAppend = "-Dsiliconrandom.benchmark.retry=true")
@Threads(1)
@Warmup(iterations = 0)
@Measurement(iterations = 1, batchSize = 1)
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class NativeRetryBenchmark {
    /** Creates a benchmark state without triggering backend discovery. */
    public NativeRetryBenchmark() {}

    /** Temporary directory failure to induce before restoring the fork's original property. */
    @Param({"missing", "unset", "empty", "whitespace", "invalid"})
    @SuppressWarnings("NotNullFieldNotInitialized")
    public String scenario;

    @SuppressWarnings("NotNullFieldNotInitialized")
    private Capabilities capabilities;

    /**
     * Caches a staging failure and restores the temporary directory in this benchmark fork only.
     *
     * @throws IOException if the scratch directory cannot be created or removed
     */
    @Setup
    @SuppressWarnings({"java:S1192", "java:S5443"})
    public void prepare() throws IOException {
        if (!Boolean.getBoolean("siliconrandom.benchmark.retry"))
            throw new IllegalStateException("A fresh benchmark fork is required");
        capabilities = SiliconRandom.capabilities();
        var cpu = capabilities.architecture() == Architecture.AARCH64 ? Source.RNDR : Source.RDRAND;
        var original = System.getProperty("java.io.tmpdir");
        Path scratch = null;
        try {
            switch (scenario) {
                case "missing" -> {
                    scratch = Files.createTempDirectory("silicon-retry-benchmark-");
                    System.setProperty("java.io.tmpdir", scratch.resolve("missing").toString());
                }
                case "unset" -> System.clearProperty("java.io.tmpdir");
                case "empty" -> System.setProperty("java.io.tmpdir", "");
                case "whitespace" -> System.setProperty("java.io.tmpdir", "   ");
                case "invalid" -> System.setProperty("java.io.tmpdir", "invalid\0directory");
                default -> throw new IllegalArgumentException(scenario);
            }
            if (capabilities.info(cpu).availability() != Availability.NATIVE_IO_FAILED)
                throw new IllegalStateException("Expected a staging I/O failure: " + cpu.info());
        } finally {
            System.setProperty("java.io.tmpdir", original);
            if (scratch != null) Files.delete(scratch);
        }
    }

    /** {@return the successful result of repeating verification, extraction and linking} */
    @Benchmark
    public boolean retry() {
        if (!capabilities.retryCpuDiscovery())
            throw new IllegalStateException("Expected exactly one retry per fork: " + capabilities.sources());
        return true;
    }
}
