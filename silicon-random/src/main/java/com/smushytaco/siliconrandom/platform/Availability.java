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

/**
 * Coarse status for discovery or a single selection attempt. Use
 * {@link SourceInfo#failureReason()} or
 * {@link com.smushytaco.siliconrandom.report.SelectionAttempt#failureReason()}
 * to distinguish failures within a category.
 */
public enum Availability {
    /** Backend ready. */
    AVAILABLE,
    /** Incompatible architecture. */
    UNSUPPORTED_ARCHITECTURE,
    /** CPU capability unavailable. */
    UNSUPPORTED_CPU,
    /** Unsupported operating system. */
    UNSUPPORTED_OS,
    /** Native access has not been enabled. */
    NATIVE_ACCESS_DISABLED,
    /** Native library failed to load. */
    NATIVE_LIBRARY_MISSING,
    /** The CPU helper failed archive decoding, size verification or SHA-256 verification. */
    NATIVE_INTEGRITY_FAILED,
    /** Discovery could not establish whether a backend is usable. */
    DISCOVERY_FAILED,
    /** A discovered backend could not open an individual reader. */
    READER_INITIALIZATION_FAILED,
    /** A reader opened but failed its startup sampling. */
    STARTUP_PROBE_FAILED,
    /** No result yet, including a recursive query during initial CPU discovery. */
    UNKNOWN,
    /** An I/O failure prevented reading or staging the CPU helper. */
    NATIVE_IO_FAILED;

    /**
     * Classifies a source rejection during discovery or selection.
     *
     * @param failure rejection for an individual candidate
     * @return status for this stage and reason
     * @throws IllegalArgumentException for runtime, health or aggregate failures
     */
    public static Availability forRejection(Failure failure) {
        return switch (failure.stage()) {
            case READER_INITIALIZATION -> READER_INITIALIZATION_FAILED;
            case STARTUP_PROBE -> STARTUP_PROBE_FAILED;
            case DISCOVERY -> switch (failure.reason()) {
                case UNSUPPORTED_ARCHITECTURE -> UNSUPPORTED_ARCHITECTURE;
                case UNSUPPORTED_CPU -> UNSUPPORTED_CPU;
                case UNSUPPORTED_OS -> UNSUPPORTED_OS;
                case NATIVE_ACCESS_DISABLED -> NATIVE_ACCESS_DISABLED;
                case NATIVE_LIBRARY_MISSING, NATIVE_LINK_FAILED -> NATIVE_LIBRARY_MISSING;
                case NATIVE_IO_FAILED -> NATIVE_IO_FAILED;
                case DISCOVERY_IN_PROGRESS -> UNKNOWN;
                default -> failure.integrityFailure() ? NATIVE_INTEGRITY_FAILED : DISCOVERY_FAILED;
            };
            case GENERATION, HEALTH_PROBE, SELECTION ->
                    throw new IllegalArgumentException("Not a source rejection: " + failure.stage());
        };
    }
}
