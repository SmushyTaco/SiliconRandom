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

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.internal.StartupFailures;
import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;

import java.io.Serial;

/** Selected generator failed. */
public class RandomGenerationException extends SourceException {
    @Serial private static final long serialVersionUID = 1L;

    static {
        StartupFailures.install(RandomGenerationException::asStartupFailure);
    }

    /**
     * Creates a failure for the affected source.
     *
     * @param source source that failed
     * @param message diagnostic description
     */
    public RandomGenerationException(Source source, String message) {
        this(source, FailureReason.GENERATION_FAILED, message);
    }

    RandomGenerationException(Source source, FailureReason reason, String message) {
        this(source, new Failure(FailureStage.GENERATION, reason, message));
    }

    RandomGenerationException(Source source, Failure failure) {
        super(source, failure);
    }

    /**
     * Associates a reader error with initial sampling while preserving the original error as cause.
     * The original exception may be shared by a reader and is never modified.
     *
     * @return the startup exception, retaining the library's specific failure type
     */
    private RandomGenerationException asStartupFailure() {
        if (failureStage() == FailureStage.STARTUP_PROBE) return this;
        var details = new Failure(FailureStage.STARTUP_PROBE, failureReason(), failure().diagnostic());
        var copy = startupCopy(details);
        copy.initCause(this);
        return copy;
    }

    /**
     * Creates a fresh exception of the appropriate library type before the cause is attached.
     *
     * @param details failure attributed to the startup probe
     * @return a new exception for this source
     */
    RandomGenerationException startupCopy(Failure details) {
        return new RandomGenerationException(source(), details);
    }
}
