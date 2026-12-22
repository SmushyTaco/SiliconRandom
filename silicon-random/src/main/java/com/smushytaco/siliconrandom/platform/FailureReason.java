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
 * Machine-readable reason for a rejection or generation failure. Diagnostic text can change.
 * A failed startup sample retains its specific cause, such as {@link #RETRY_LIMIT_EXCEEDED}.
 * The selection status for these failures is {@link Availability#STARTUP_PROBE_FAILED}.
 * Retry eligibility refers only to explicit CPU rediscovery.
 */
public enum FailureReason {
    /** The selected source does not support this JVM architecture. */
    UNSUPPORTED_ARCHITECTURE,
    /** The instruction was ruled out by platform feature detection. */
    UNSUPPORTED_CPU,
    /** The operating system has no supported binding. */
    UNSUPPORTED_OS,
    /** The core module lacks native access permission. */
    NATIVE_ACCESS_DISABLED,
    /** A required native resource was missing. */
    NATIVE_LIBRARY_MISSING,
    /** The platform library could not be loaded or linked. */
    NATIVE_LINK_FAILED,
    /** Reading or staging a CPU helper failed. */
    NATIVE_IO_FAILED(true),
    /** Decoding the native archive entry failed. */
    NATIVE_ARCHIVE_CORRUPT,
    /** The helper contained fewer or more bytes than expected. */
    NATIVE_SIZE_MISMATCH,
    /** The helper did not match its compiled SHA-256 digest. */
    NATIVE_DIGEST_MISMATCH,
    /** SHA-256 was unavailable, so the helper could not be verified. */
    NATIVE_DIGEST_UNAVAILABLE,
    /** Recursive discovery observed an unresolved CPU binding. */
    DISCOVERY_IN_PROGRESS,
    /** The SUN provider or its DRBG service was missing. */
    JDK_DRBG_UNAVAILABLE,
    /** Discovery failed before a reader could be created. */
    DISCOVERY_FAILED,
    /** The isolated Windows ARM64 probe could not start. */
    PROBE_LAUNCH_FAILED(true),
    /** The isolated probe exceeded its time limit. */
    PROBE_TIMEOUT(true),
    /** The thread waiting for the probe was interrupted. */
    PROBE_INTERRUPTED(true),
    /** The process crashed or returned an unrecognized exit status. */
    PROBE_INVALID_RESULT(true),
    /** The probe could not pin or verify the current processor. */
    PROBE_AFFINITY_FAILED(true),
    /** The probe could not establish complete, stable processor coverage. */
    PROBE_COVERAGE_INCOMPLETE(true),
    /** A discovered backend could not open a reader. */
    READER_INITIALIZATION_FAILED,
    /** An extended startup check detected repeated words. */
    STARTUP_CHECK_FAILED,
    /** A hardware stall exhausted the retry budget. */
    RETRY_LIMIT_EXCEEDED,
    /** A hardware stall exceeded its deadline. */
    GENERATION_TIMEOUT,
    /** A hardware read failed. */
    HARDWARE_FAILURE,
    /** A native OS randomness service reported an error. */
    NATIVE_RANDOM_FAILED,
    /** A reader failed to produce valid output. */
    GENERATION_FAILED,
    /** All candidates failed. Inspect the ordered selection attempts for individual reasons. */
    NO_AVAILABLE_SOURCE;

    private final boolean retryable;

    FailureReason() {
        this(false);
    }

    FailureReason(boolean retryable) {
        this.retryable = retryable;
    }

    /** Checks whether this reason can arise during the supplied operation. */
    boolean supports(FailureStage stage) {
        return switch (this) {
            case READER_INITIALIZATION_FAILED -> stage == FailureStage.READER_INITIALIZATION;
            case STARTUP_CHECK_FAILED -> stage == FailureStage.STARTUP_PROBE;
            case RETRY_LIMIT_EXCEEDED, GENERATION_TIMEOUT, HARDWARE_FAILURE,
                    NATIVE_RANDOM_FAILED, GENERATION_FAILED ->
                    stage == FailureStage.STARTUP_PROBE || stage == FailureStage.GENERATION
                            || stage == FailureStage.HEALTH_PROBE;
            case NO_AVAILABLE_SOURCE -> stage == FailureStage.SELECTION;
            default -> stage == FailureStage.DISCOVERY;
        };
    }

    /**
     * Returns whether a cached CPU failure of this kind permits explicit rediscovery.
     * This does not predict whether another generation request will succeed.
     *
     * @return whether {@link com.smushytaco.siliconrandom.Capabilities#retryCpuDiscovery()} can retry this reason
     */
    public boolean retryable() {
        return retryable;
    }
}
