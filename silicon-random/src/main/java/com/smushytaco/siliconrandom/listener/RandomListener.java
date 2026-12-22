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

package com.smushytaco.siliconrandom.listener;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.platform.SourceInfo;

/**
 * Receives synchronous callbacks without random output. Implementations must be thread-safe and
 * return promptly. Nested requests have isolated temporary storage, even on the same generator.
 * Guard against unbounded recursion and do not reuse the outer request's destination. Exceptions
 * from callbacks propagate. A failed generation callback counts as a failed request when
 * statistics are enabled. Time in transition callbacks following a stall counts toward its
 * retry budget. Both transitions in a mixed batch are recorded before notification. If a
 * callback throws, subsequent callbacks for that batch are skipped.
 */
public interface RandomListener {
    /**
     * Called once after selection.
     *
     * @param source selected source
     */
    default void onSourceSelected(Source source) {}

    /**
     * Called when a candidate cannot be used, including a rejected fallback partner. The preferred
     * source may still be selected. Inspect {@link SourceInfo#failureReason()} for the cause
     * and {@link SourceInfo#retryable()} for CPU rediscovery eligibility.
     *
     * @param info unavailable source and reason
     */
    default void onSourceUnavailable(SourceInfo info) {}

    /**
     * Called when a temporary stall causes the paired instruction to supply output.
     *
     * @param preferred stalled instruction
     * @param fallback instruction supplying bytes
     */
    default void onFallback(Source preferred, Source fallback) {}

    /**
     * Called when the preferred instruction supplies output again.
     *
     * @param fallback previous instruction
     * @param preferred recovered instruction
     */
    default void onRecovery(Source fallback, Source preferred) {}

    /**
     * Called during a generator operation.
     *
     * @param source source being retried
     * @param attempt one-based retry number for the current stall
     */
    default void onRetry(Source source, int attempt) {}

    /**
     * Called on a terminal generation failure. If this callback throws a different exception,
     * the original failure is attached to it as a suppressed exception when suppression is enabled.
     *
     * @param source failing source
     * @param exception terminal failure with structured details in {@link RandomGenerationException#failure()}
     */
    default void onFailure(Source source, RandomGenerationException exception) {}
}
