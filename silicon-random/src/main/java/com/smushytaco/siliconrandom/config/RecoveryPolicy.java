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

package com.smushytaco.siliconrandom.config;

import java.time.Duration;
import java.util.Objects;

/**
 * Bounds the spacing between fresh entropy probes during temporary CPU fallback. Probe at the first
 * read after either the byte or the time budget expires.
 *
 * @param initialBytes initial fallback allowance in bytes, a positive multiple of eight
 * @param maximumBytes maximum fallback allowance in bytes, a multiple of eight
 * @param maximumDelay positive upper bound on probe spacing while requests continue
 */
public record RecoveryPolicy(int initialBytes, int maximumBytes, Duration maximumDelay) {
    private static final RecoveryPolicy DEFAULTS =
            new RecoveryPolicy(8, 4096, Duration.ofMillis(1));

    /** Validates the window sizes and the monotonic clock interval. */
    public RecoveryPolicy {
        Objects.requireNonNull(maximumDelay);
        if (initialBytes < 8
                || maximumBytes < initialBytes
                || initialBytes % 8 != 0
                || maximumBytes % 8 != 0
                || !maximumDelay.isPositive()
                || maximumDelay.compareTo(Duration.ofNanos(Long.MAX_VALUE)) > 0)
            throw new IllegalArgumentException("Invalid recovery window or delay");
    }

    /**
     * Returns the 8-byte to 4-KiB policy with a one-millisecond deadline.
     *
     * @return the 8-byte to 4-KiB policy with a one-millisecond deadline
     */
    public static RecoveryPolicy defaults() {
        return DEFAULTS;
    }

    /**
     * Returns a new builder initialized with the default recovery policy.
     *
     * @return a new builder initialized with the default recovery policy
     */
    public static Builder builder() {
        return new Builder();
    }

    /** Builder for an immutable recovery policy. */
    public static final class Builder {
        private int initial = DEFAULTS.initialBytes;
        private int maximum = DEFAULTS.maximumBytes;
        private Duration delay = DEFAULTS.maximumDelay;

        private Builder() {}

        /**
         * Sets the first fallback window.
         *
         * @param bytes first allowance after a stalled read
         * @return this builder
         */
        public Builder initialBytes(int bytes) {
            initial = bytes;
            return this;
        }

        /**
         * Caps the fallback window.
         *
         * @param bytes largest allowance after repeated misses
         * @return this builder
         */
        public Builder maximumBytes(int bytes) {
            maximum = bytes;
            return this;
        }

        /**
         * Limits how long to wait between recovery attempts while generating.
         *
         * @param value longest delay before a subsequent call retries the preferred instruction
         * @return this builder
         */
        public Builder maximumDelay(Duration value) {
            delay = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Returns the validated recovery policy.
         *
         * @return the validated recovery policy
         */
        public RecoveryPolicy build() {
            return new RecoveryPolicy(initial, maximum, delay);
        }
    }
}
