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

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.SourceType;

import java.util.Objects;
import java.util.Optional;

/**
 * Backend readiness independent of momentary entropy supply.
 *
 * @param source mechanism
 * @param backend integration layer
 * @param nativeWordSize bits per hardware read or zero for byte APIs
 * @param failure structured explanation when unavailable, empty on success
 */
public record SourceInfo(
        Source source,
        Backend backend,
        int nativeWordSize,
        Optional<Failure> failure) {
    /**
     * Creates a snapshot whose availability is derived from its failure.
     *
     * @throws IllegalArgumentException for an invalid native word size or a non-selection failure
     */
    public SourceInfo {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(backend, "backend");
        if (source.isHardware() ? nativeWordSize <= 0 : nativeWordSize != 0)
            throw new IllegalArgumentException("Invalid native word size for " + source);
        Objects.requireNonNull(failure, "failure").ifPresent(Availability::forRejection);
    }

    /** {@return the output category of this source} */
    public SourceType type() {
        return source.type();
    }

    /** {@return the status implied by the failure, or {@link Availability#AVAILABLE} on success} */
    public Availability availability() {
        return failure.map(Availability::forRejection).orElse(Availability.AVAILABLE);
    }

    /** {@return the machine-readable reason, or an empty value on success} */
    public Optional<FailureReason> failureReason() {
        return failure.map(Failure::reason);
    }

    /** {@return the operation that failed, empty when no failure was recorded} */
    public Optional<FailureStage> failureStage() {
        return failure.map(Failure::stage);
    }

    /** {@return the diagnostic for display, or an empty value on success} */
    public Optional<String> diagnostic() {
        return failure.map(Failure::diagnostic);
    }

    /** {@return whether this snapshot describes a failure eligible for explicit CPU rediscovery} */
    public boolean retryable() {
        return failure.isPresent() && failure.get().retryable();
    }

    /** {@return whether the native helper failed verification} */
    public boolean integrityFailure() {
        return availability() == Availability.NATIVE_INTEGRITY_FAILED;
    }

    /**
     * Returns true if this process can use the backend.
     *
     * @return true if this process can use the backend
     */
    public boolean available() {
        return failure.isEmpty();
    }

    /**
     * Returns true for an instruction-based backend.
     *
     * @return true for an instruction-based backend
     */
    @SuppressWarnings("unused")
    public boolean hardwareBacked() {
        return source.isHardware();
    }
}
