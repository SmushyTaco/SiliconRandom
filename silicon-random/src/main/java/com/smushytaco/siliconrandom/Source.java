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

package com.smushytaco.siliconrandom;

import com.smushytaco.siliconrandom.platform.SourceInfo;

/** The actual mechanism used to obtain bytes. Hardware sources require CPU and OS support. */
public enum Source {
    /** x86 conditioned entropy. */
    RDSEED(SourceType.CONDITIONED_ENTROPY),
    /** x86 deterministic hardware generator. */
    RDRAND(SourceType.HARDWARE_DRBG),
    /** ARM hardware generator reseeded for this read. */
    RNDRRS(SourceType.RESEEDED_HARDWARE_DRBG),
    /** ARM deterministic hardware generator. */
    RNDR(SourceType.HARDWARE_DRBG),
    /** Native system randomness API. */
    OS(SourceType.OPERATING_SYSTEM),
    /** Platform JDK DRBG. */
    JDK(SourceType.JVM);

    private final SourceType type;

    Source(SourceType type) {
        this.type = type;
    }

    /**
     * Returns the source's generation mechanism.
     *
     * @return the source's generation mechanism
     */
    public SourceType type() {
        return type;
    }

    /**
     * Returns whether this source calls a CPU instruction directly.
     *
     * @return whether this source calls a CPU instruction directly
     */
    public boolean isHardware() {
        return type != SourceType.OPERATING_SYSTEM && type != SourceType.JVM;
    }

    /**
     * Returns whether native access is needed in the core module.
     *
     * @return whether native access is needed in the core module
     */
    public boolean requiresNativeAccess() {
        return this != JDK;
    }

    /**
     * Returns whether discovery found a usable backend.
     *
     * @return whether discovery found a usable backend
     */
    public boolean isAvailable() {
        return info().available();
    }

    /**
     * Returns immutable discovery details. Use {@link SourceInfo#failureReason()} to
     * inspect a rejection without parsing text, and {@link SourceInfo#retryable()} to check
     * eligibility for explicit CPU rediscovery.
     *
     * @return immutable discovery details
     */
    public SourceInfo info() {
        return Capabilities.current().info(this);
    }
}
