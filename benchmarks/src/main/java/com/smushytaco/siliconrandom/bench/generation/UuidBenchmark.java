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
import org.openjdk.jmh.annotations.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Measures UUID throughput and allocation with a generator per worker. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class UuidBenchmark {
    private static final Logger LOGGER = LoggerFactory.getLogger(UuidBenchmark.class);

    /** Creates an uninitialized worker. */
    public UuidBenchmark() {}

    /** Automatic source selection or the name of a supported source. */
    @Param({"JDK", "OS", "AUTO"})
    public String backend = "JDK";

    @SuppressWarnings("NotNullFieldNotInitialized")
    private SiliconRandom generator;

    /** Selects and warms up the generator outside the measured loop. */
    @Setup
    public void setup() {
        generator = backend.equals("AUTO")
                ? SiliconRandom.auto()
                : SiliconRandom.require(Source.valueOf(backend));
        generator.nextUUID();
        LOGGER.info("Selected {}, virtual worker = {}", generator.source(), Thread.currentThread().isVirtual());
    }

    /** {@return a version 4 UUID from the selected backend} */
    @Benchmark
    public UUID uuid() {
        return generator.nextUUID();
    }
}
