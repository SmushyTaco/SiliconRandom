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
import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureReason;

import java.io.Serial;

/** Retry budget exhausted. */
public class RetryLimitExceededException extends RandomGenerationException {
    @Serial private static final long serialVersionUID = 1L;

    /**
     * Creates a failure for the affected source.
     *
     * @param source source that failed
     * @param message diagnostic description
     */
    public RetryLimitExceededException(Source source, String message) {
        super(source, FailureReason.RETRY_LIMIT_EXCEEDED, message);
    }

    private RetryLimitExceededException(Source source, Failure details) {
        super(source, details);
    }

    @Override
    RandomGenerationException startupCopy(Failure details) {
        return new RetryLimitExceededException(source(), details);
    }
}
