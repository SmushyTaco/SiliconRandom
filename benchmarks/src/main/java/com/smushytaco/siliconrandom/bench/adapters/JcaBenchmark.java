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

package com.smushytaco.siliconrandom.bench.adapters;

import com.smushytaco.siliconrandom.jca.SiliconSecureRandom;
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.*;

import java.security.DrbgParameters;
import java.security.SecureRandom;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** Measures normal output and explicit reseeding of the OS-supplemented JCA provider. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class JcaBenchmark {
    private final byte[] destination = new byte[32];
    private final DrbgParameters.Reseed parameters = DrbgParameters.reseed(false, null);
    @SuppressWarnings("NotNullFieldNotInitialized")
    private SecureRandom random;
    private long seed;

    /** Creates a worker with a reusable output array. */
    public JcaBenchmark() {}

    /** Selects generator ownership while keeping destination arrays local to each worker. */
    @State(Scope.Benchmark)
    public static class Trial {
        /** Creates the trial configuration. */
        public Trial() {}

        /** Whether all workers draw from the same generator. */
        @Param({"false", "true"})
        public boolean shared;

        @Nullable private SecureRandom generator;

        /** Creates the shared generator before any worker starts measuring. */
        @Setup
        public void setup() {
            if (shared) generator = SiliconSecureRandom.osSeeded();
        }
    }

    /**
     * Selects the OS-supplemented generator outside the timed loop.
     *
     * @param trial generator ownership for this trial
     */
    @Setup
    public void setup(Trial trial) {
        random = trial.shared ? Objects.requireNonNull(trial.generator) : SiliconSecureRandom.osSeeded();
    }

    /** {@return a reusable 32-byte array filled through the provider} */
    @Benchmark
    public byte[] array() {
        random.nextBytes(destination);
        return destination;
    }

    /** {@return a boolean from a one-byte request} */
    @Benchmark
    public boolean flag() {
        return random.nextBoolean();
    }

    /** {@return a uniform float from a three-byte request} */
    @Benchmark
    public float fraction() {
        return random.nextFloat();
    }

    /** {@return an integer from a four-byte request} */
    @Benchmark
    public int integer() {
        return random.nextInt();
    }

    /** {@return an integer from zero inclusive to 33 exclusive} */
    @Benchmark
    public int bounded() {
        return random.nextInt(33);
    }

    /** {@return one scalar draw through the provider} */
    @Benchmark
    public long word() {
        return random.nextLong();
    }

    /** {@return a uniform double in the half-open interval [0, 1)} */
    @Benchmark
    public double unit() {
        return random.nextDouble();
    }

    /** {@return a standard normal sample from the factory generator} */
    @Benchmark
    public double gaussian() {
        return random.nextGaussian();
    }

    /** Measures conversion, application and cleanup of a nonzero supplemental long seed. */
    @Benchmark
    public void seedLong() {
        random.setSeed(++seed);
    }

    /** Measures an explicit JDK reseed including collection and application of the supplement. */
    @Benchmark
    public void reseed() {
        random.reseed();
    }

    /** Measures a successful explicit reseed with prebuilt DRBG parameters. */
    @Benchmark
    public void reseedWithParameters() {
        random.reseed(parameters);
    }
}
