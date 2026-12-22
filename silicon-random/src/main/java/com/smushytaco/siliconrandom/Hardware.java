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
import com.smushytaco.siliconrandom.exception.SourceUnavailableException;
import com.smushytaco.siliconrandom.internal.Discovery;
import com.smushytaco.siliconrandom.internal.Engine;

import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Instruction-specific hardware reads. Single-attempt methods return empty on temporary
 * unavailability, and throw {@link SourceUnavailableException} on unsupported hardware. Other reads
 * use the default bounded retry policy.
 *
 * <p>If the resource loader calls a read method recursively while the CPU helper is first
 * loading, the nested call throws {@link SourceUnavailableException}. A later call can use
 * the result of the original discovery.
 */
public final class Hardware {
    private Hardware() {}

    // Unmeasured, fixed-source reads share immutable policy and a thread-safe native reader.
    // Failed discovery is never wrapped in an ExceptionInInitializerError.
    private static final ConcurrentHashMap<Source, Engine> ENGINES = new ConcurrentHashMap<>();

    private static Engine engine(Source source) {
        var cached = ENGINES.get(source);
        if (cached != null) return cached;

        // Discovery may invoke a resource loader that calls Hardware again. Never hold
        // a map reservation while acquiring the capabilities monitor or calling the loader.
        var reader = Discovery.current().reader(source);
        var candidate = new Engine(source, reader, RandomConfig.defaults(), Engine.QUIET);
        var existing = ENGINES.putIfAbsent(source, candidate);
        return existing == null ? candidate : existing;
    }

    private static long word(Source source) {
        return engine(source).word(false);
    }

    private static OptionalLong single(Source source) {
        return engine(source).tryWord();
    }

    /**
     * Returns one RDRAND word.
     *
     * @return one RDRAND word
     */
    public static long rdrand() {
        return word(Source.RDRAND);
    }

    /**
     * Returns one RDRAND word if ready.
     *
     * @return one RDRAND word if ready
     */
    public static OptionalLong tryRdrand() {
        return single(Source.RDRAND);
    }

    /**
     * Returns one RDSEED word.
     *
     * @return one RDSEED word
     */
    public static long rdseed() {
        return word(Source.RDSEED);
    }

    /**
     * Returns one RDSEED word if ready.
     *
     * @return one RDSEED word if ready
     */
    public static OptionalLong tryRdseed() {
        return single(Source.RDSEED);
    }

    /**
     * Returns one RNDR word.
     *
     * @return one RNDR word
     */
    public static long rndr() {
        return word(Source.RNDR);
    }

    /**
     * Returns one RNDR word if ready.
     *
     * @return one RNDR word if ready
     */
    @SuppressWarnings("UnusedReturnValue")
    public static OptionalLong tryRndr() {
        return single(Source.RNDR);
    }

    /**
     * Returns one RNDRRS word.
     *
     * @return one RNDRRS word
     */
    public static long rndrrs() {
        return word(Source.RNDRRS);
    }

    /**
     * Returns one RNDRRS word if ready.
     *
     * @return one RNDRRS word if ready
     */
    @SuppressWarnings("UnusedReturnValue")
    public static OptionalLong tryRndrrs() {
        return single(Source.RNDRRS);
    }

    /**
     * Returns true for usable CPU instructions.
     *
     * @param source candidate
     * @return true for usable CPU instructions
     */
    public static boolean supports(Source source) {
        return source.isHardware() && source.isAvailable();
    }

    /**
     * Returns process capabilities.
     *
     * @return process capabilities
     */
    public static Capabilities capabilities() {
        return Capabilities.current();
    }
}
