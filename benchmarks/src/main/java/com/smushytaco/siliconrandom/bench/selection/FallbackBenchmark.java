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
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/**
 * Measures construction after discovery has rejected native candidates. Each fork replaces the
 * launcher's native-access arguments to reproduce a portable JVM selecting the JDK fallback.
 */
@State(Scope.Thread)
@Fork(value = 2, jvmArgs = "--illegal-native-access=deny")
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class FallbackBenchmark {
    /** Creates worker-local benchmark state. */
    public FallbackBenchmark() {}

    /** Selection order, with five rejected candidates for AUTO and three for FAST. */
    @Param({"AUTO", "FAST"})
    public String backend = "AUTO";

    /** Verifies that the fork measures the intended fallback path before warming up. */
    @Setup
    public void setup() {
        var rng = construct();
        int expected = backend.equals("AUTO") ? 6 : 4;
        if (SiliconRandom.capabilities().nativeAccessEnabled()
                || rng.source() != Source.JDK
                || rng.selectionReport().attempts().size() != expected)
            throw new IllegalStateException("Run this benchmark in a fork without native access");
    }

    /** {@return an independent generator including its startup check and selection report} */
    @Benchmark
    public SiliconRandom construct() {
        return backend.equals("AUTO") ? SiliconRandom.auto() : SiliconRandom.fast();
    }
}
