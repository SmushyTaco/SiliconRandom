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

package com.smushytaco.siliconrandom.bench.generation;

import com.smushytaco.siliconrandom.Hardware;
import com.smushytaco.siliconrandom.platform.Architecture;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/**
 * Measures steady-state hardware cache hits. Requires native access and RDRAND on x86-64
 * or RNDR on AArch64. Hardware discovery and the first cache insertion occur during setup.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class HardwareBenchmark {
    /** Constructs a trial without triggering discovery. */
    public HardwareBenchmark() {}

    private boolean arm;

    /** Selects and warms the platform instruction with a single attempt. */
    @Setup
    public void setup() {
        arm = Hardware.capabilities().architecture() == Architecture.AARCH64;
        if (arm) Hardware.tryRndr();
        else Hardware.tryRdrand();
    }

    /** {@return a hardware word using the cached reader and default bounded retries} */
    @Benchmark
    public long word() {
        return arm ? Hardware.rndr() : Hardware.rdrand();
    }
}
