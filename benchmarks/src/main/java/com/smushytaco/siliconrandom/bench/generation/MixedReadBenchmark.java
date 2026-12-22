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

import com.smushytaco.siliconrandom.SiliconRandom;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/** Measures how interleaved scalar reads affect reuse of JDK block and tail arrays. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class MixedReadBenchmark {
    private final SiliconRandom rng = SiliconRandom.jdk();
    private final byte[] output = new byte[16385];
    private int iteration;

    /** Creates one JDK generator and destination per worker. */
    public MixedReadBenchmark() {}

    /**
     * Alternates 8,191-byte and 8,192-byte slices, each followed by one word.
     *
     * @return the additional random word
     */
    @Benchmark
    public long alternatingSliceAndWord() {
        rng.nextBytes(output, 1, 8191 + (iteration++ & 1));
        return rng.nextLong();
    }

    /**
     * Fills one 8 KiB block and an 8,191-byte tail, then draws one word.
     *
     * @return the additional random word
     */
    @Benchmark
    public long blockTailAndWord() {
        rng.nextBytes(output, 1, 16383);
        return rng.nextLong();
    }

    /**
     * Measures the same block and tail without a scalar read.
     *
     * @return the array containing the filled slice
     */
    @Benchmark
    public byte[] blockAndTail() {
        rng.nextBytes(output, 1, 16383);
        return output;
    }
}
