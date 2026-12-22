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
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.report.GenerationReport;
import com.smushytaco.siliconrandom.report.RandomStatistics;
import org.openjdk.jmh.annotations.*;

import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Measures report and statistics allocation for zero, one and two contributing sources. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class ReportsBenchmark {
    private final byte[] small = new byte[32];
    private final byte[] block = new byte[256];
    private final byte[] empty = new byte[0];
    private final SiliconRandom os = SiliconRandom.os();
    private final SiliconRandom mixed =
            BenchmarkSources.select(
                    SiliconRandom.builder()
                            .sources(Source.RDSEED, Source.RDRAND)
                            .statistics(true)
                            .dynamicFallback(true)
                            .startupCheck(StartupCheck.NONE)
                            .configuration(),
                    Engine.QUIET,
                    source ->
                            (out, size) -> {
                                int count = source == Source.RDSEED ? Long.BYTES : size;
                                out.asSlice(0, count).fill((byte) 1);
                                return count;
                            });

    /** Creates reusable destinations and generators for this worker. */
    public ReportsBenchmark() {}

    /** Populates both synthetic counters once so every snapshot has two sources. */
    @Setup
    public void setup() {
        mixed.nextBytes(new byte[16]);
        if (mixed.statistics().bytesBySource().size() != 2)
            throw new IllegalStateException("Expected two contributing sources");
    }

    /** {@return contributors to one real 32-byte OS fill into a reused array} */
    @Benchmark
    public Set<Source> osFillWithSources() {
        return os.nextBytesWithSources(small);
    }

    /** {@return cumulative contributors to the synthetic mixed fill, without another read} */
    @Benchmark
    public Set<Source> mixedSourcesUsed() {
        return mixed.sourcesUsed();
    }

    /** {@return a report for an unaligned 32-byte OS fill inside a larger array} */
    @Benchmark
    public GenerationReport rangeReport() {
        return os.generate(block, 13, 32);
    }

    /** {@return a zero-length report with no contributing sources} */
    @Benchmark
    public GenerationReport emptyReport() {
        return os.generate(empty);
    }

    /** {@return a report for a 256-byte OS fill, including generation time} */
    @Benchmark
    public GenerationReport singleSourceReport() {
        return os.generate(block);
    }

    /** {@return a fresh two-source statistics snapshot without an additional fill} */
    @Benchmark
    public RandomStatistics mixedStatistics() {
        return mixed.statistics();
    }
}
