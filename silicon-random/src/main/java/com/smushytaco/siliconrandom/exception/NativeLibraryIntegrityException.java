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

import java.io.Serial;

/**
 * The CPU helper's archive entry could not be decoded, or its size or SHA-256 failed
 * verification against the metadata compiled into the core.
 * The rejected image is never extracted or loaded. Check the distribution and classpath
 * for damaged or conflicting resources before retrying in a new class loader.
 *
 * @see Availability#NATIVE_INTEGRITY_FAILED
 */
public final class NativeLibraryIntegrityException extends NativeLibraryLoadException {
    @Serial private static final long serialVersionUID = 1L;

    /**
     * Creates a failure for the affected source.
     *
     * @param source source that failed
     * @param failure verification failure
     * @throws IllegalArgumentException if the reason is unrelated to integrity
     */
    public NativeLibraryIntegrityException(Source source, Failure failure) {
        if (!failure.integrityFailure()) throw new IllegalArgumentException("Expected an integrity failure");
        super(source, failure);
    }
}
