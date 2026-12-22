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

import java.io.Serial;

/**
 * All candidates failed. The final candidate is the reported source and individual causes are
 * suppressed.
 */
public class NoAvailableSourceException extends SourceUnavailableException {
    @Serial private static final long serialVersionUID = 1L;

    /**
     * Creates a failure for the affected source.
     *
     * @param source source that failed
     * @param message diagnostic description
     */
    public NoAvailableSourceException(Source source, String message) {
        super(source, message);
    }
}
