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
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;

import java.io.Serial;

/** Requested source is unavailable. */
public class SourceUnavailableException extends SourceException {
    @Serial private static final long serialVersionUID = 1L;

    /**
     * Creates a reader initialization failure for a discovered source.
     *
     * @param source source that failed
     * @param message diagnostic description
     */
    public SourceUnavailableException(Source source, String message) {
        this(source, new Failure(FailureStage.READER_INITIALIZATION, FailureReason.READER_INITIALIZATION_FAILED, message));
    }

    /**
     * Preserves the details of an unavailable source.
     *
     * @param source affected source
     * @param failure rejection captured by the backend
     * @throws IllegalArgumentException if the failure is unrelated to source selection
     */
    public SourceUnavailableException(Source source, Failure failure) {
        super(source, failure);
        Availability.forRejection(failure);
    }
}
