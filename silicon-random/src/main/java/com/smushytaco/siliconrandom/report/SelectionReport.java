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

import java.util.List;

/**
 * Immutable startup selection. Generators that select the same first choice can share a report.
 * Runtime transitions and later discovery retries do not change it.
 *
 * @param attempts candidates tried in order
 * @param selectedSource successful candidate
 * @param usedFallback whether an earlier candidate failed
 */
public record SelectionReport(
        List<SelectionAttempt> attempts, Source selectedSource, boolean usedFallback) {
    /** Snapshots the candidate history. */
    public SelectionReport {
        attempts = List.copyOf(attempts);
    }
}
