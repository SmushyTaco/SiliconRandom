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
import com.smushytaco.siliconrandom.Source;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.openjdk.jmh.annotations.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.security.Provider;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;

/** One shared generator and independent output buffers per worker. */
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
@State(Scope.Benchmark)
public class RandomBenchmark {
    private static final Logger LOGGER = LoggerFactory.getLogger(RandomBenchmark.class);

    /** Constructs a state for JMH. */
    public RandomBenchmark() {}

    /** Source name, AUTO, FAST, SECURE, BC or an externally supplied JCA provider. */
    @Param({"AUTO", "FAST", "OS", "JDK", "SECURE", "BC"})
    public String backend = "AUTO";

    private RandomGenerator rng = RandomGenerator.getDefault();

    /**
     * Sets up the requested generator and forces initial seeding outside measurement.
     *
     * @throws Exception if a requested backend is absent or cannot start
     */
    @Setup
    public void setup() throws Exception {
        rng =
                switch (backend) {
                    case "AUTO" -> SiliconRandom.auto();
                    case "FAST" -> SiliconRandom.fast();
                    case "SECURE" -> new SecureRandom();
                    case "BC" -> SecureRandom.getInstance("DEFAULT", new BouncyCastleProvider());
                    case "EXTERNAL" -> {
                        var provider =
                                Class.forName(System.getProperty("bench.provider"))
                                        .asSubclass(Provider.class)
                                        .getConstructor()
                                        .newInstance();
                        yield SecureRandom.getInstance(
                                System.getProperty("bench.algorithm"), provider);
                    }
                    default -> SiliconRandom.require(Source.valueOf(backend));
                };
        rng.nextLong();
        LOGGER.info("Selected {}", rng instanceof SiliconRandom sr ? sr.source() : rng);
    }

    /** Per-thread array. */
    @State(Scope.Thread)
    public static class Output {
        /** Constructs an output holder. */
        public Output() {}

        /** Requested bytes per operation. */
        @Param({"32", "4096", "65536"})
        public int size;

        private byte[] bytes = new byte[0];

        private byte[] chunk = new byte[0];

        /**
         * Prepares a staging block only for requests above the BC provider limit.
         *
         * @param trial generator selected for this trial
         */
        @Setup
        @SuppressWarnings("ConstantValue")
        public void allocate(RandomBenchmark trial) {
            bytes = new byte[size];
            if (trial.backend.equals("BC") && size > 32768) {
                if (size % 32768 != 0)
                    throw new IllegalArgumentException("Large BC sizes must be multiples of 32 KiB");
                chunk = new byte[32768];
            }
        }
    }

    /** {@return a scalar draw} */
    @Benchmark
    public long scalar() {
        return rng.nextLong();
    }

    /** {@return a bounded integer} */
    @Benchmark
    public int bounded() {
        return rng.nextInt(1000);
    }

    /**
     * {@return the filled array}
     *
     * @param output worker buffer
     */
    @Benchmark
    public byte[] bulk(Output output) {
        if (output.chunk.length == 0) {
            rng.nextBytes(output.bytes);
        } else {
            // BC limits each request to 262,144 bits. Include assembly in the timed operation.
            for (int offset = 0; offset < output.size; offset += output.chunk.length) {
                rng.nextBytes(output.chunk);
                System.arraycopy(output.chunk, 0, output.bytes, offset, output.chunk.length);
            }
        }
        return output.bytes;
    }
}
