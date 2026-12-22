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

package com.smushytaco.siliconrandom.internal;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.report.RandomStatistics;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/** Per-generator accounting. Only enabled generators allocate the adders. */
final class Counters {
    /** Shared immutable result when cumulative statistics are disabled. */
    static final RandomStatistics DISABLED =
            new RandomStatistics(false, 0, 0, 0, 0, 0, Duration.ZERO, 0, 0, Map.of());

    private final LongAdder primaryBytes = new LongAdder();
    private final LongAdder alternateBytes = new LongAdder();
    private final LongAdder fallbacks = new LongAdder();
    private final LongAdder recoveries = new LongAdder();
    private final LongAdder requests = new LongAdder();
    private final LongAdder failures = new LongAdder();
    private final LongAdder attempts = new LongAdder();
    private final LongAdder retries = new LongAdder();
    private final LongAdder elapsed = new LongAdder();

    /** Records the contributions to one successfully completed request. */
    void completed(long size, long alternate) {
        if (alternate < size) primaryBytes.add(size - alternate);
        if (alternate > 0) alternateBytes.add(alternate);
    }

    /** Counts work even if generation or a callback failed. */
    void finish(long words, long extra, long switches, long recovered, long nanos, boolean success) {
        if (words != 0) attempts.add(words);
        if (extra != 0) retries.add(extra);
        if (switches != 0) fallbacks.add(switches);
        if (recovered != 0) recoveries.add(recovered);
        elapsed.add(nanos);
        if (!success) failures.increment();
        requests.increment();
    }

    /** Creates a weakly consistent view for concurrent callers. */
    RandomStatistics snapshot(Source source, @Nullable HardwarePair pair) {
        long primary = primaryBytes.sum();
        long alternate = alternateBytes.sum();
        var totals = totals(source, pair, primary, alternate);
        return new RandomStatistics(
                true,
                primary + alternate,
                requests.sum(),
                attempts.sum(),
                retries.sum(),
                failures.sum(),
                Duration.ofNanos(elapsed.sum()),
                fallbacks.sum(),
                recoveries.sum(),
                totals);
    }

    static Map<Source, Long> totals(
            Source source, @Nullable HardwarePair pair, long primary, long alternate) {
        if (pair != null && alternate > 0) {
            return primary > 0
                    ? Map.of(source, primary, pair.fallback, alternate)
                    : Map.of(pair.fallback, alternate);
        }
        return primary > 0 ? Map.of(source, primary) : Map.of();
    }
}
