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
import com.smushytaco.siliconrandom.platform.FailureStage;
import com.smushytaco.siliconrandom.report.SelectionAttempt;

import java.io.Serial;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;

/**
 * Every candidate failed. The ordered rejections are also attached as suppressed exceptions.
 * A request for just one source throws its specific exception directly.
 */
public final class NoAvailableSourceException extends SiliconRandomException {
    @Serial private static final long serialVersionUID = 2L;

    /** Serializable snapshot independent of later additions to the suppressed exception list. */
    private final List<SourceException> rejections;

    /**
     * Captures the original exceptions in preference order.
     *
     * @param failures one rejection per candidate
     * @throws IllegalArgumentException for fewer than two distinct candidates or non-selection failures
     */
    public NoAvailableSourceException(List<? extends SourceException> failures) {
        this(failures.toArray(SourceException[]::new));
    }

    private NoAvailableSourceException(SourceException[] failures) {
        super(new Failure(FailureStage.SELECTION, FailureReason.NO_AVAILABLE_SOURCE,
                "No source available: " + attempts(List.of(failures))));
        if (failures.length < 2) throw new IllegalArgumentException("Expected multiple rejected sources");
        var seen = EnumSet.noneOf(Source.class);
        for (var error : failures) {
            if (!seen.add(error.source())) throw new IllegalArgumentException("Duplicate source");
            addSuppressed(error);
        }
        rejections = List.of(failures);
    }

    /** {@return whether at least one rejected candidate permits explicit CPU rediscovery} */
    @Override
    public boolean hasRetryableFailure() {
        for (var rejection : rejections)
            if (rejection.hasRetryableFailure()) return true;
        return false;
    }

    /** {@return whether native helper verification failed for any rejected candidate} */
    @Override
    public boolean hasIntegrityFailure() {
        for (var rejection : rejections)
            if (rejection.hasIntegrityFailure()) return true;
        return false;
    }

    /** {@return an immutable snapshot of the rejected candidates in selection order} */
    public List<SelectionAttempt> attempts() {
        return attempts(rejections);
    }

    private static List<SelectionAttempt> attempts(List<SourceException> failures) {
        return failures.stream()
                .map(error -> new SelectionAttempt(error.source(), Optional.of(error.failure())))
                .toList();
    }
}
