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

package com.smushytaco.siliconrandom.internal;

import org.jspecify.annotations.Nullable;

import java.lang.foreign.MemorySegment;

/**
 * Writes only the first {@code size} bytes of a possibly larger buffer. A short hardware read means
 * that the next word was unavailable.
 */
@FunctionalInterface
public interface Reader {
    /**
     * Fills the requested prefix and returns the number of completed bytes.
     *
     * @param output destination whose prefix will be filled
     * @param size requested byte count
     * @return the number of bytes supplied
     * @throws Throwable if the backend fails to produce output
     */
    int read(MemorySegment output, int size) throws Throwable;

    /**
     * Ordinary backends require no per-request resources.
     *
     * @return a scope to close after the fill, or null for stateless readers
     */
    default @Nullable FillScope beginFill() {
        return null;
    }
}
