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

import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.listener.RandomListener;

import java.util.function.Function;

/** Allows controlled readers in this source set without publishing a generator injection API. */
@org.jspecify.annotations.NullMarked
public final class BenchmarkSources {
    private BenchmarkSources() {}

    /**
     * Creates a generator with a reader factory controlled by the caller.
     *
     * @param policy generator settings
     * @param listener callbacks to observe
     * @param readers synthetic backends
     * @return the selected generator
     */
    public static SiliconRandom select(
            RandomConfig policy, RandomListener listener, Function<Source, Reader> readers) {
        return SiliconRandom.select(policy, listener, readers);
    }
}
