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

/** Failure reported by an operating system randomness function. */
public final class NativeRandomException extends RandomGenerationException {
    @Serial private static final long serialVersionUID = 1L;

    /** Name of the system function that reported the error. */
    private final String operation;

    /** Native status value. */
    private final int errorCode;

    /**
     * Records an operating system error.
     *
     * @param operation name of the native function
     * @param code original native status code
     * @param reason diagnostic description
     */
    public NativeRandomException(String operation, int code, String reason) {
        super(
                Source.OS,
                FailureReason.NATIVE_RANDOM_FAILED,
                operation
                        + " failed ("
                        + code
                        + ", 0x"
                        + Integer.toHexString(code)
                        + "): "
                        + reason);
        this.operation = operation;
        errorCode = code;
    }

    /**
     * Returns the native function name.
     *
     * @return the native function name
     */
    public String operation() {
        return operation;
    }

    /**
     * Returns the original errno, OSStatus or NTSTATUS value.
     *
     * @return the original errno, OSStatus or NTSTATUS value
     */
    public int errorCode() {
        return errorCode;
    }

    private NativeRandomException(NativeRandomException original, Failure details) {
        super(Source.OS, details);
        operation = original.operation;
        errorCode = original.errorCode;
    }

    @Override
    RandomGenerationException startupCopy(Failure details) {
        return new NativeRandomException(this, details);
    }
}
