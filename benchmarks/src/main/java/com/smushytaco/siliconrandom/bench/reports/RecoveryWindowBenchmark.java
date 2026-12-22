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

package com.smushytaco.siliconrandom.bench.reports;

import com.smushytaco.siliconrandom.BenchmarkSources;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.internal.Engine;
import org.openjdk.jmh.annotations.*;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Measures reservations using synthetic readers so the host CPU cannot affect the stall rate.
 * Each window supplies two eight-byte reads. The first opens it and the second consumes the rest.
 */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class RecoveryWindowBenchmark {
    private final SiliconRandom generator = BenchmarkSources.select(
            SiliconRandom.builder()
                    .sources(Source.RDSEED, Source.RDRAND)
                    .dynamicFallback(true)
                    .startupCheck(StartupCheck.NONE)
                    .recoveryPolicy(new RecoveryPolicy(16, 16, Duration.ofMinutes(1)))
                    .configuration(),
            Engine.QUIET,
            source -> (out, size) -> {
                if (source == Source.RDSEED) return 0;
                out.fill((byte) 7);
                return size;
            });

    /** Creates an independent fallback policy and generator for each worker. */
    public RecoveryWindowBenchmark() {}

    /** {@return one synthetic fallback word, including recovery window management} */
    @Benchmark
    public long forcedFallback() {
        return generator.nextLong();
    }
}
