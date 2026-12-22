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

import java.math.BigInteger;
import java.util.concurrent.TimeUnit;

/**
 * Measures bounded draws with a reused exclusive upper bound and one JDK generator per worker.
 * Includes a power of two with no rejections and a 4096-bit bound that rejects about half
 * of the candidates, alongside a small interval and a decimal bound.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class BoundedIntegerBenchmark {
    /** Constructs an uninitialized worker state. */
    public BoundedIntegerBenchmark() {}

    /** Exclusive bound for each sampling scenario. */
    @Param({"37", "2^256", "10^75", "2^4095+1"})
    public String bound = "37";

    @SuppressWarnings("NotNullFieldNotInitialized")
    private BigInteger limit;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private SiliconRandom rng;

    /** Creates the bound and generator outside the timed loop. */
    @Setup
    public void setup() {
        limit = switch (bound) {
            case "37" -> BigInteger.valueOf(37);
            case "2^256" -> BigInteger.ONE.shiftLeft(256);
            case "10^75" -> BigInteger.TEN.pow(75);
            case "2^4095+1" -> BigInteger.ONE.shiftLeft(4095).add(BigInteger.ONE);
            default -> throw new IllegalArgumentException(bound);
        };
        rng = SiliconRandom.jdk();
    }

    /** {@return a uniform nonnegative sample below the configured upper bound} */
    @Benchmark
    public BigInteger draw() {
        return rng.nextBigInteger(limit);
    }
}
