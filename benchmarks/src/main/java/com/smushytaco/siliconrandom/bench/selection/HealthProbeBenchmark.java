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
import com.smushytaco.siliconrandom.report.HealthReport;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/** Measures a complete health probe on a long-lived worker, including report creation. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class HealthProbeBenchmark {
    /** Selects the native OS backend or the JDK provider as a control. */
    @Param({"OS", "JDK"})
    public String backend = "OS";

    @SuppressWarnings("NotNullFieldNotInitialized")
    private SiliconRandom generator;

    /** Creates an uninitialized worker state. */
    public HealthProbeBenchmark() {}

    /** Seeds the worker's independent generator and warms the probe outside measurement. */
    @Setup
    public void setup() {
        generator = backend.equals("OS") ? SiliconRandom.os() : SiliconRandom.jdk();
        generator.probe();
    }

    /** {@return the report from one probe of up to sixteen reads} */
    @Benchmark
    public HealthReport probe() {
        return generator.probe();
    }
}
