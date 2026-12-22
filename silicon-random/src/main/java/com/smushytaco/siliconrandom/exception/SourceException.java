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

import java.io.Serial;
import java.util.Objects;

/** Base for failures attributable to one specific source. */
public abstract class SourceException extends SiliconRandomException {
    @Serial private static final long serialVersionUID = 1L;

    /** Mechanism responsible for this failure. */
    private final Source source;

    SourceException(Source source, Failure failure) {
        super(failure);
        this.source = Objects.requireNonNull(source, "source");
    }

    /** {@return the affected source} */
    public final Source source() {
        return source;
    }
}
