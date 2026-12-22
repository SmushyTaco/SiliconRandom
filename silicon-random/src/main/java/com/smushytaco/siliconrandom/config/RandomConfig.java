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

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;

import java.time.Duration;
import java.util.*;

/**
 * Immutable selection and per-stall retry limits. Timeouts bound retries, not blocking OS calls.
 *
 * @param sources unique candidates in preference order
 * @param maxRetries maximum retry rounds per uninterrupted hardware stall
 * @param retryStrategy wait policy
 * @param retryTimeout positive per-stall budget including retry and transition callbacks
 * @param statisticsEnabled collect performance counters
 * @param startupCheck operational check for candidates
 * @param recoveryPolicy spacing of preferred-source probes during CPU fallback
 * @param dynamicFallback allow a temporary switch to a paired CPU source in the list
 */
public record RandomConfig(
        List<Source> sources,
        int maxRetries,
        RetryStrategy retryStrategy,
        Duration retryTimeout,
        boolean statisticsEnabled,
        StartupCheck startupCheck,
        boolean dynamicFallback,
        RecoveryPolicy recoveryPolicy) {

    /**
     * Creates a policy with the default recovery intervals.
     *
     * @param sources ordered candidates
     * @param maxRetries maximum retries per stall
     * @param retryStrategy wait policy
     * @param retryTimeout retry budget
     * @param statisticsEnabled enable counters
     * @param probeOnCreation require a basic startup check
     * @param dynamicFallback allow temporary CPU fallback
     */
    public RandomConfig(
            List<Source> sources,
            int maxRetries,
            RetryStrategy retryStrategy,
            Duration retryTimeout,
            boolean statisticsEnabled,
            boolean probeOnCreation,
            boolean dynamicFallback) {
        this(
                sources,
                maxRetries,
                retryStrategy,
                retryTimeout,
                statisticsEnabled,
                probeOnCreation ? StartupCheck.BASIC : StartupCheck.NONE,
                dynamicFallback,
                RecoveryPolicy.defaults());
    }

    /**
     * Returns whether selection requires a successful startup sample.
     *
     * @return whether selection requires a successful startup sample
     */
    public boolean probeOnCreation() {
        return startupCheck != StartupCheck.NONE;
    }

    /**
     * Creates a configuration with a fixed source after selection.
     *
     * @param sources ordered candidates
     * @param maxRetries maximum retries per stall
     * @param retryStrategy wait policy
     * @param retryTimeout retry budget
     * @param statisticsEnabled enable counters
     * @param probeOnCreation sample before selection
     */
    public RandomConfig(
            List<Source> sources,
            int maxRetries,
            RetryStrategy retryStrategy,
            Duration retryTimeout,
            boolean statisticsEnabled,
            boolean probeOnCreation) {
        this(
                sources,
                maxRetries,
                retryStrategy,
                retryTimeout,
                statisticsEnabled,
                probeOnCreation,
                false);
    }

    /** Validates limits and snapshots the unique sources in the caller's preference order. */
    public RandomConfig {
        sources = List.copyOf(sources);
        if (sources.isEmpty() || EnumSet.copyOf(sources).size() != sources.size())
            throw new IllegalArgumentException("Provide at least one source and no duplicates");
        Objects.requireNonNull(retryStrategy);
        Objects.requireNonNull(startupCheck);
        Objects.requireNonNull(recoveryPolicy);
        if (maxRetries < 0
                || retryTimeout.isNegative()
                || retryTimeout.isZero()
                || retryTimeout.compareTo(Duration.ofNanos(Long.MAX_VALUE)) > 0)
            throw new IllegalArgumentException("Invalid retry limits");
    }

    private static final List<Source> DEFAULT_ORDER =
            List.of(
                    Source.RDSEED,
                    Source.RNDRRS,
                    Source.RDRAND,
                    Source.RNDR,
                    Source.OS,
                    Source.JDK);
    // Presets hold only immutable settings. Startup checks and recovery state
    // belong to each newly selected generator.
    private static final RandomConfig DEFAULTS = preset(DEFAULT_ORDER, true);
    private static final RandomConfig HARDWARE =
            preset(DEFAULT_ORDER.stream().filter(Source::isHardware).toList(), true);
    private static final RandomConfig FRESH = preset(List.of(Source.RDSEED, Source.RNDRRS), false);
    private static final RandomConfig FAST =
            preset(List.of(Source.RDRAND, Source.RNDR, Source.OS, Source.JDK), false);
    private static final Map<Source, RandomConfig> PINNED = pinnedPolicies();

    private static Map<Source, RandomConfig> pinnedPolicies() {
        var policies = new EnumMap<Source, RandomConfig>(Source.class);
        for (var source : Source.values()) policies.put(source, preset(List.of(source), false));
        return Collections.unmodifiableMap(policies);
    }

    /**
     * Selects one source with the default retry policy and no fallback.
     *
     * @param source the only permitted source
     * @return the immutable single-source policy
     */
    public static RandomConfig pinned(Source source) {
        return PINNED.get(Objects.requireNonNull(source));
    }

    private static RandomConfig preset(List<Source> sources, boolean dynamic) {
        return new RandomConfig(
                sources, 256, RetryStrategy.ADAPTIVE, Duration.ofMillis(500), false, true, dynamic);
    }

    /**
     * Returns RDSEED, RNDRRS, RDRAND, RNDR, OS and JDK in preference order with dynamic CPU
     * fallback.
     *
     * @return RDSEED, RNDRRS, RDRAND, RNDR, OS and JDK in preference order with dynamic CPU
     *     fallback
     */
    public static RandomConfig defaults() {
        return DEFAULTS;
    }

    /**
     * Returns the default preference order restricted to CPU instructions with dynamic fallback.
     *
     * @return the default preference order restricted to CPU instructions with dynamic fallback
     */
    public static RandomConfig hardwareOnly() {
        return HARDWARE;
    }

    /**
     * Returns conditioned or freshly reseeded hardware sources only.
     *
     * @return conditioned or freshly reseeded hardware sources only
     */
    public static RandomConfig freshEntropyOnly() {
        return FRESH;
    }

    /**
     * Returns a bulk generation policy trying RDRAND, RNDR, OS and JDK in that order.
     *
     * @return a bulk generation policy trying RDRAND, RNDR, OS and JDK in that order
     */
    public static RandomConfig fast() {
        return FAST;
    }

    /**
     * Returns the native OS source only.
     *
     * @return the native OS source only
     */
    public static RandomConfig operatingSystem() {
        return pinned(Source.OS);
    }

    /**
     * Returns a mutable copy without any callbacks.
     *
     * @return a mutable copy without any callbacks
     */
    public SiliconRandom.Builder toBuilder() {
        return new SiliconRandom.Builder(this);
    }
}
