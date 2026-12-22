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
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.*;

import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Compares sharing a generator with giving each long-lived worker its own generator. */
@State(Scope.Benchmark)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class SharingBenchmark {
    /** Constructs the shared benchmark state. */
    public SharingBenchmark() {}

    /** Source policy for both sharing modes. */
    @Param({"AUTO", "FAST", "JDK"})
    public String backend = "AUTO";

    /** Generator ownership for the current trial. */
    @Param({"SHARED", "PER_WORKER"})
    @SuppressWarnings("java:S1192")
    public String ownership = "SHARED";

    private @Nullable SiliconRandom shared;

    private SiliconRandom create() {
        return switch (backend) {
            case "AUTO" -> SiliconRandom.auto();
            case "FAST" -> SiliconRandom.fast();
            case "JDK" -> SiliconRandom.jdk();
            default -> throw new IllegalArgumentException(backend);
        };
    }

    /** Initializes the shared instance outside the measurement loop. */
    @Setup
    public void setup() {
        if (ownership.equals("SHARED")) shared = create();
    }

    /** Each worker owns its destination regardless of generator ownership. */
    @State(Scope.Thread)
    public static class Worker {
        /** Constructs the worker state. */
        public Worker() {}

        @SuppressWarnings("NotNullFieldNotInitialized")
        private SiliconRandom rng;
        private final byte[] output = new byte[256];

        /**
         * Selects and warms up the generator once per worker.
         *
         * @param trial shared benchmark configuration
         */
        @Setup
        public void setup(SharingBenchmark trial) {
            rng =
                    switch (trial.ownership) {
                        case "SHARED" -> Objects.requireNonNull(trial.shared);
                        case "PER_WORKER" -> trial.create();
                        default -> throw new IllegalArgumentException(trial.ownership);
                    };
            rng.nextLong();
        }
    }

    /**
     * Draws one word.
     *
     * @param worker worker-local state
     * @return a random word
     */
    @Benchmark
    public long scalar(Worker worker) {
        return worker.rng.nextLong();
    }

    /**
     * Fills a 256-byte array and requests only the contributors to this fill.
     *
     * @param worker worker-local destination and generator reference
     * @return contributing sources for this worker's request
     */
    @Benchmark
    public Set<Source> bulkWithSources(Worker worker) {
        return worker.rng.nextBytesWithSources(worker.output);
    }

    /**
     * Fills a fixed block to compare batching with scalar reads.
     *
     * @param worker worker-local state
     * @return the filled 256-byte block
     */
    @Benchmark
    public byte[] bulk(Worker worker) {
        worker.rng.nextBytes(worker.output);
        return worker.output;
    }
}
