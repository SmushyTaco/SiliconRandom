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

import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.UnaryOperator;

/**
 * One-way access to the exception package's private startup conversion. Creating a generation
 * exception initializes its class and installs the converter before the engine can catch it.
 */
public final class StartupFailures {
    @SuppressWarnings("java:S3077")
    private static volatile @Nullable UnaryOperator<RandomGenerationException> converter;

    private StartupFailures() {}

    /**
     * Installs the exception implementation's method reference once during class initialization.
     *
     * @param factory conversion preserving the specific exception type and cause
     * @throws IllegalStateException if a converter is already installed
     */
    public static synchronized void install(UnaryOperator<RandomGenerationException> factory) {
        if (converter != null) throw new IllegalStateException("Startup converter already installed");
        converter = Objects.requireNonNull(factory);
    }

    /** Returns a startup failure without modifying the reader's exception. */
    static RandomGenerationException from(RandomGenerationException error) {
        return Objects.requireNonNull(converter).apply(error);
    }
}
