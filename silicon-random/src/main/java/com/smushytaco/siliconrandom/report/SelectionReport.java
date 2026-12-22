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

package com.smushytaco.siliconrandom.report;

import com.smushytaco.siliconrandom.Source;

import java.util.EnumSet;
import java.util.List;

/**
 * Immutable startup selection. Generators that select the same first choice can share a report.
 * Runtime transitions and later discovery retries do not change it.
 *
 * @param attempts candidates tried in order
 */
public record SelectionReport(List<SelectionAttempt> attempts) {
    /**
     * Snapshots the candidate history.
     *
     * @throws IllegalArgumentException unless candidates are unique and only the last succeeded
     */
    public SelectionReport {
        attempts = List.copyOf(attempts);
        if (attempts.isEmpty()) throw new IllegalArgumentException("Missing selected source");
        var seen = EnumSet.noneOf(Source.class);
        for (int i = 0; i < attempts.size(); i++) {
            var attempt = attempts.get(i);
            if (!seen.add(attempt.source()) || attempt.available() != (i == attempts.size() - 1))
                throw new IllegalArgumentException("Invalid selection history");
        }
    }

    /** {@return the candidate that passed selection} */
    public Source selectedSource() {
        return attempts.getLast().source();
    }

    /** {@return whether an earlier candidate failed during selection} */
    public boolean usedFallback() {
        return attempts.size() > 1;
    }
}
