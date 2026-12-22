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
import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.config.StartupCheck;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/** Isolates the cost of constructing OS generators from an already validated policy. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class ConstructionBenchmark {
    /** Creates worker-local benchmark state. */
    public ConstructionBenchmark() {}

    /** Whether each new generator collects its own cumulative statistics. */
    @Param({"false", "true"})
    public boolean statistics;

    /** Startup sampling policy for each new generator. */
    @Param({"NONE", "BASIC"})
    public StartupCheck startup = StartupCheck.BASIC;

    @SuppressWarnings("NotNullFieldNotInitialized")
    private RandomConfig policy;

    /** Validates the reusable settings and warms up OS discovery outside the timed loop. */
    @Setup
    public void setup() {
        policy = RandomConfig.operatingSystem().toBuilder()
                .statistics(statistics)
                .startupCheck(startup)
                .configuration();
        SiliconRandom.create(policy);
    }

    /** {@return an independent generator created from the same immutable settings} */
    @Benchmark
    public SiliconRandom configured() {
        return SiliconRandom.create(policy);
    }
}
