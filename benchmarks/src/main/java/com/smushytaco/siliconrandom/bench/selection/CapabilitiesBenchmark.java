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

import com.smushytaco.siliconrandom.Capabilities;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.platform.SourceInfo;
import org.openjdk.jmh.annotations.*;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Measures repeated capability queries after backend discovery has completed. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class CapabilitiesBenchmark {
    private final Capabilities capabilities = SiliconRandom.capabilities();

    /** Creates a worker with a reference to the process-wide capabilities. */
    public CapabilitiesBenchmark() {}

    /** Resolves all backends before the first measurement. */
    @Setup
    public void setup() {
        capabilities.sources();
    }

    /** {@return diagnostics for every source, including unavailable ones} */
    @Benchmark
    public Map<Source, SourceInfo> sources() {
        return capabilities.sources();
    }

    /** {@return all available sources, including software backends} */
    @Benchmark
    public Set<Source> availableSources() {
        return capabilities.availableSources();
    }

    /** {@return only available CPU instructions} */
    @Benchmark
    public Set<Source> hardwareSources() {
        return capabilities.hardwareSources();
    }
}
