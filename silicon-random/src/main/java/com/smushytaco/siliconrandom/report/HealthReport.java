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
import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * Operational sample. This does not assess the quality of entropy.
 *
 * @param source selected mechanism
 * @param timestamp when the probe finished
 * @param successfulReads completed words
 * @param failedReads unsuccessful attempts
 * @param elapsed time spent probing
 * @param failure terminal backend exception details, empty for ordinary hardware misses
 */
public record HealthReport(
        Source source,
        Instant timestamp,
        long successfulReads,
        long failedReads,
        Duration elapsed,
        Optional<Failure> failure) {
    /**
     * Validates the counters and optional terminal failure.
     *
     * @throws IllegalArgumentException for inconsistent counts, elapsed time or stage
     */
    public HealthReport {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(timestamp, "timestamp");
        Objects.requireNonNull(failure, "failure");
        if (successfulReads < 0 || failedReads < 0 || elapsed.isNegative()
                || (successfulReads == 0 && failedReads == 0))
            throw new IllegalArgumentException("Invalid probe measurements");
        if (failure.isPresent() && (failedReads == 0 || failure.get().stage() != FailureStage.HEALTH_PROBE))
            throw new IllegalArgumentException("Expected a failed health probe read");
    }

    /** {@return failed on any terminal error or zero successes, degraded on intermittent misses} */
    public HealthStatus status() {
        if (failure.isPresent() || successfulReads == 0) return HealthStatus.FAILED;
        return failedReads == 0 ? HealthStatus.HEALTHY : HealthStatus.DEGRADED;
    }

    /** {@return the cause of a backend exception, empty for missed reads alone} */
    public Optional<FailureReason> failureReason() {
        return failure.map(Failure::reason);
    }

    /** {@return the operation that failed, empty when no failure was recorded} */
    public Optional<FailureStage> failureStage() {
        return failure.map(Failure::stage);
    }

    /** {@return the backend diagnostic, if present} */
    public Optional<String> diagnostic() {
        return failure.map(Failure::diagnostic);
    }

    /** {@return whether the failure permits explicit CPU rediscovery} */
    public boolean retryable() {
        return failure.isPresent() && failure.get().retryable();
    }

    /** {@return whether native helper verification failed} */
    public boolean integrityFailure() {
        return failure.isPresent() && failure.get().integrityFailure();
    }
}
