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

import java.util.Optional;

/**
 * Backend readiness independent of momentary entropy supply.
 *
 * @param source mechanism
 * @param type output category
 * @param availability discovery result
 * @param backend integration layer
 * @param nativeWordSize bits per hardware read or zero for byte APIs
 * @param diagnostic reason when unavailable
 */
public record SourceInfo(
        Source source,
        SourceType type,
        Availability availability,
        Backend backend,
        int nativeWordSize,
        Optional<String> diagnostic) {
    /**
     * Returns true if this process can use the backend.
     *
     * @return true if this process can use the backend
     */
    public boolean available() {
        return availability == Availability.AVAILABLE;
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
