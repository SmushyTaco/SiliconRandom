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
import com.smushytaco.siliconrandom.config.RandomConfig;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/** Measures validation separately from selection with a custom source order. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class ConfigurationBenchmark {
    /** Creates a worker with no prevalidated configuration. */
    public ConfigurationBenchmark() {}

    /** {@return a new default builder snapshot without discovery or startup sampling} */
    @Benchmark
    public RandomConfig snapshot() {
        return SiliconRandom.builder().configuration();
    }

    /** {@return a newly validated and probed generator preferring the OS over the JDK} */
    @Benchmark
    public SiliconRandom prefer() {
        return SiliconRandom.prefer(Source.OS, Source.JDK);
    }
}
