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

import com.smushytaco.siliconrandom.SiliconRandom;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/**
 * Measures first CPU discovery, including verification, extraction and linking. Each fork takes
 * one sample. JVM process startup and shutdown cleanup are outside the measurement.
 */
@Fork(5)
@Threads(1)
@Warmup(iterations = 0)
@Measurement(iterations = 1, batchSize = 1)
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class NativeInitializationBenchmark {
    /** Constructs a benchmark without initializing SiliconRandom. */
    public NativeInitializationBenchmark() {}

    /** {@return the loaded state after discovery on a supported platform with native access} */
    @Benchmark
    public boolean discover() {
        var capabilities = SiliconRandom.capabilities();
        if (!capabilities.nativeLibraryLoaded())
            throw new IllegalStateException("CPU helper unavailable: " + capabilities.sources());
        return true;
    }
}
