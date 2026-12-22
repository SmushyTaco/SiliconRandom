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

package com.smushytaco.siliconrandom.bench.selection;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.platform.Architecture;
import org.openjdk.jmh.annotations.*;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

/** Compares cached rejection with optional and strict OS construction after discovery. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class OptionalSelectionBenchmark {
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Source unsupported;

    /** Creates a worker whose sources are resolved during setup. */
    public OptionalSelectionBenchmark() {}

    /** Selects an incompatible instruction and verifies OS availability outside the timed loop. */
    @Setup
    public void setup() {
        unsupported = SiliconRandom.capabilities().architecture() == Architecture.AARCH64
                ? Source.RDRAND : Source.RNDR;
        if (unsupported.isAvailable() || SiliconRandom.tryCreate(unsupported).isPresent())
            throw new IllegalStateException("Expected an incompatible instruction");
        if (SiliconRandom.tryCreate(Source.OS).isEmpty())
            throw new IllegalStateException("OS backend required for the successful lookup control");
    }

    /** {@return the empty result for an instruction already rejected by discovery} */
    @Benchmark
    public Optional<SiliconRandom> unavailable() {
        return SiliconRandom.tryCreate(unsupported);
    }

    /** {@return a newly sampled OS generator through optional selection} */
    @Benchmark
    public Optional<SiliconRandom> available() {
        return SiliconRandom.tryCreate(Source.OS);
    }

    /** {@return a newly sampled OS generator through strict selection as a control} */
    @Benchmark
    public SiliconRandom strict() {
        return SiliconRandom.require(Source.OS);
    }
}
