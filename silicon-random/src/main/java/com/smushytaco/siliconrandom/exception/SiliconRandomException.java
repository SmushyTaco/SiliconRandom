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

package com.smushytaco.siliconrandom.exception;

import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;

import java.io.Serial;

/** Base failure in source selection or byte generation. */
public abstract class SiliconRandomException extends RuntimeException {
    @Serial private static final long serialVersionUID = 2L;

    /** Immutable details captured at the failure site. */
    private final Failure failure;

    SiliconRandomException(Failure failure) {
        super(failure.diagnostic());
        this.failure = failure;
    }

    /** {@return the structured failure captured when this exception was created} */
    public Failure failure() {
        return failure;
    }

    /** {@return the operation during which this failure arose} */
    public FailureStage failureStage() {
        return failure.stage();
    }

    /** {@return the machine-readable cause of the failure} */
    public FailureReason failureReason() {
        return failure.reason();
    }

    /**
     * Checks this failure or, for an aggregate, all rejected candidates. This describes
     * eligibility for explicit CPU rediscovery and does not trigger a retry.
     *
     * @return whether at least one failure permits explicit CPU rediscovery
     */
    public boolean hasRetryableFailure() {
        return failure.retryable();
    }

    /** {@return whether native helper verification failed for this source or any rejected candidate} */
    public boolean hasIntegrityFailure() {
        return failure.integrityFailure();
    }
}
