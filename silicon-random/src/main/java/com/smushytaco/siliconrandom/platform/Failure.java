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

package com.smushytaco.siliconrandom.platform;

import java.io.Serial;
import java.io.Serializable;
import java.util.Objects;

/**
 * Immutable details captured at a failure site. A reason can occur in different stages.
 * Use the stage and reason for program logic. The diagnostic is intended for display.
 *
 * @param stage operation that failed
 * @param reason machine-readable cause
 * @param diagnostic human-readable explanation
 */
public record Failure(FailureStage stage, FailureReason reason, String diagnostic) implements Serializable {
    @Serial private static final long serialVersionUID = 1L;

    /**
     * Validates the operation and cause.
     *
     * @throws IllegalArgumentException if the reason cannot occur at the given stage
     */
    public Failure {
        Objects.requireNonNull(stage, "stage");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(diagnostic, "diagnostic");
        if (!reason.supports(stage))
            throw new IllegalArgumentException(reason + " cannot occur during " + stage);
    }

    /** {@return whether explicit CPU rediscovery can retry this failure} */
    public boolean retryable() {
        return reason.retryable();
    }

    /** {@return whether native helper verification failed} */
    public boolean integrityFailure() {
        return switch (reason) {
            case NATIVE_ARCHIVE_CORRUPT, NATIVE_SIZE_MISMATCH, NATIVE_DIGEST_MISMATCH,
                    NATIVE_DIGEST_UNAVAILABLE -> true;
            default -> false;
        };
    }
}
