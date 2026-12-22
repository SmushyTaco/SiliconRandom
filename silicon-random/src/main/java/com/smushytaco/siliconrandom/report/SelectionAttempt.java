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
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;

import java.util.Objects;
import java.util.Optional;

/**
 * One step in source selection.
 *
 * @param source candidate
 * @param failure structured rejection, empty for a successful candidate
 */
public record SelectionAttempt(Source source, Optional<Failure> failure) {
    /**
     * Creates an attempt whose status is derived from the optional failure.
     *
     * @throws IllegalArgumentException if the failure cannot describe a rejected candidate
     */
    public SelectionAttempt {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(failure, "failure").ifPresent(Availability::forRejection);
    }

    /** {@return whether the candidate was selected} */
    public boolean available() {
        return failure.isEmpty();
    }

    /** {@return the status implied by the failure, or {@link Availability#AVAILABLE} on success} */
    public Availability availability() {
        return failure.map(Availability::forRejection).orElse(Availability.AVAILABLE);
    }

    /** {@return the machine-readable reason, or an empty value on success} */
    public Optional<FailureReason> failureReason() {
        return failure.map(Failure::reason);
    }

    /** {@return the operation that failed, empty when no failure was recorded} */
    public Optional<FailureStage> failureStage() {
        return failure.map(Failure::stage);
    }

    /** {@return the diagnostic for display, or an empty value on success} */
    public Optional<String> diagnostic() {
        return failure.map(Failure::diagnostic);
    }

    /** {@return whether this snapshot describes a failure eligible for explicit CPU rediscovery} */
    public boolean retryable() {
        return failure.isPresent() && failure.get().retryable();
    }

    /** {@return whether the native helper failed verification} */
    public boolean integrityFailure() {
        return availability() == Availability.NATIVE_INTEGRITY_FAILED;
    }
}
