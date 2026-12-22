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
import com.smushytaco.siliconrandom.exception.SiliconRandomException;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.listener.RandomListener;
import org.jspecify.annotations.Nullable;

import java.time.Duration;
import java.util.*;

/**
 * Immutable selection and per-stall retry limits. Timeouts bound retries, not blocking OS calls.
 *
 * <p>Use {@link SiliconRandom#builder()} or {@link #toBuilder()} to customize a policy.
 * Instances have value equality and never retain listeners or runtime state.
 */
public final class RandomConfig {
    private final List<Source> sources;
    private final int maxRetries;
    private final RetryStrategy retryStrategy;
    private final Duration retryTimeout;
    private final boolean statisticsEnabled;
    private final StartupCheck startupCheck;
    private final boolean dynamicFallback;
    private final RecoveryPolicy recoveryPolicy;

    private RandomConfig(
            List<Source> sources,
            int maxRetries,
            RetryStrategy retryStrategy,
            Duration retryTimeout,
            boolean statisticsEnabled,
            StartupCheck startupCheck,
            boolean dynamicFallback,
            RecoveryPolicy recoveryPolicy) {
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
        this.sources = sources;
        this.maxRetries = maxRetries;
        this.retryStrategy = retryStrategy;
        this.retryTimeout = retryTimeout;
        this.statisticsEnabled = statisticsEnabled;
        this.startupCheck = startupCheck;
        this.dynamicFallback = dynamicFallback;
        this.recoveryPolicy = recoveryPolicy;
    }

    /** {@return unique candidates in preference order} */
    public List<Source> sources() {
        return sources;
    }

    /** {@return maximum retry rounds per uninterrupted hardware stall} */
    public int maxRetries() {
        return maxRetries;
    }

    /** {@return wait policy} */
    public RetryStrategy retryStrategy() {
        return retryStrategy;
    }

    /** {@return positive retry budget per stall, including retry and transition callbacks} */
    public Duration retryTimeout() {
        return retryTimeout;
    }

    /** {@return whether to collect performance counters} */
    public boolean statisticsEnabled() {
        return statisticsEnabled;
    }

    /** {@return operational check for candidate readers} */
    public StartupCheck startupCheck() {
        return startupCheck;
    }

    /** {@return whether paired CPU instructions may temporarily alternate} */
    public boolean dynamicFallback() {
        return dynamicFallback;
    }

    /** {@return spacing of recovery probes during CPU fallback} */
    public RecoveryPolicy recoveryPolicy() {
        return recoveryPolicy;
    }

    /**
     * Compares every policy setting, including the order of candidate sources.
     *
     * @param other object to compare, possibly null
     * @return true if both policies have identical settings
     */
    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof RandomConfig that
                && sources.equals(that.sources)
                && maxRetries == that.maxRetries
                && retryStrategy == that.retryStrategy
                && retryTimeout.equals(that.retryTimeout)
                && statisticsEnabled == that.statisticsEnabled
                && startupCheck == that.startupCheck
                && dynamicFallback == that.dynamicFallback
                && recoveryPolicy.equals(that.recoveryPolicy);
    }

    /** {@return a hash of the ordered source list and all generation settings} */
    @Override
    public int hashCode() {
        return Objects.hash(sources, maxRetries, retryStrategy, retryTimeout, statisticsEnabled,
                startupCheck, dynamicFallback, recoveryPolicy);
    }

    /** {@return a description of the configuration without listeners or generator state} */
    @Override
    public String toString() {
        return "RandomConfig[sources=" + sources + ", maxRetries=" + maxRetries
                + ", retryStrategy=" + retryStrategy + ", retryTimeout=" + retryTimeout
                + ", statisticsEnabled=" + statisticsEnabled + ", startupCheck=" + startupCheck
                + ", dynamicFallback=" + dynamicFallback + ", recoveryPolicy=" + recoveryPolicy + "]";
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
                sources, 256, RetryStrategy.ADAPTIVE, Duration.ofMillis(500), false,
                StartupCheck.BASIC, dynamic, RecoveryPolicy.defaults());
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
    public Builder toBuilder() {
        return new Builder(this);
    }

    /** Mutable, single-threaded builder. Instances created by it share no mutable configuration. */
    public static final class Builder {
        private List<Source> order;
        private int retries;
        private RetryStrategy strategy;
        private Duration timeout;
        private boolean stats;
        private StartupCheck startup;
        private RecoveryPolicy recovery;
        private boolean dynamicDefault;
        private @Nullable Boolean dynamicOverride;
        private RandomListener callbacks = Engine.QUIET;

        /**
         * Copies a configuration into a mutable builder without a listener.
         *
         * @param config settings to copy
         */
        private Builder(RandomConfig config) {
            order = config.sources();
            retries = config.maxRetries();
            strategy = config.retryStrategy();
            timeout = config.retryTimeout();
            stats = config.statisticsEnabled();
            startup = config.startupCheck();
            recovery = config.recoveryPolicy();
            dynamicDefault = config.dynamicFallback();
        }

        /**
         * Sets the exact source preference order.
         *
         * @param first preferred source
         * @param alternatives other allowed sources
         * @return this builder
         */
        public Builder sources(Source first, Source... alternatives) {
            var ordered = new ArrayList<Source>();
            ordered.add(first);
            Collections.addAll(ordered, alternatives);
            return sources(ordered);
        }

        /**
         * Sets the exact source preference order.
         *
         * @param sources ordered nonempty candidate list
         * @return this builder
         */
        public Builder sources(List<Source> sources) {
            order = List.copyOf(sources);
            dynamicDefault = false;
            return this;
        }

        /**
         * Returns this builder restricted to hardware, preferring RDSEED and RNDRRS.
         *
         * @return this builder restricted to hardware, preferring RDSEED and RNDRRS
         */
        public Builder hardwareOnly() {
            order = RandomConfig.hardwareOnly().sources();
            dynamicDefault = true;
            return this;
        }

        /**
         * Returns this builder restricted to seed instructions.
         *
         * @return this builder restricted to seed instructions
         */
        public Builder freshEntropyOnly() {
            return sources(RandomConfig.freshEntropyOnly().sources());
        }

        /**
         * Returns this builder with the source order from {@link RandomConfig#fast()}.
         *
         * @return this builder with the source order from {@link RandomConfig#fast()}
         */
        public Builder fast() {
            return sources(RandomConfig.fast().sources());
        }

        /**
         * Overrides the selected policy's default. A temporary switch requires both instructions in
         * the list with RDSEED before RDRAND or RNDRRS before RNDR. No sources are added.
         *
         * @param value whether to allow temporary CPU fallback and recovery
         * @return this builder
         */
        public Builder dynamicFallback(boolean value) {
            dynamicOverride = value;
            return this;
        }

        /**
         * Limits retry rounds during each uninterrupted stall. A round can include both
         * instructions and an immediate preferred-source recheck.
         *
         * @param value maximum consecutive retries without progress
         * @return this builder
         */
        public Builder maxRetries(int value) {
            retries = value;
            return this;
        }

        /**
         * Sets the time budget for a stall, including retry and transition callbacks after
         * detection. A callback already running is never interrupted.
         *
         * @param value positive retry deadline
         * @return this builder
         */
        public Builder retryTimeout(Duration value) {
            timeout = value;
            return this;
        }

        /**
         * Sets how the calling thread waits between attempts.
         *
         * @param value waiting policy
         * @return this builder
         */
        public Builder retryStrategy(RetryStrategy value) {
            strategy = value;
            return this;
        }

        /**
         * Enables or disables cumulative counters. Disabled generators allocate no cumulative
         * counters and can still produce per-request reports.
         *
         * @param value enable statistics
         * @return this builder
         */
        public Builder statistics(boolean value) {
            stats = value;
            return this;
        }

        /**
         * Chooses how to check each source before selection.
         *
         * @param value check to perform before accepting a candidate
         * @return this builder
         */
        public Builder startupCheck(StartupCheck value) {
            startup = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Configures when to retry a stalled instruction.
         *
         * @param value recovery spacing for dynamic CPU fallback
         * @return this builder
         */
        public Builder recoveryPolicy(RecoveryPolicy value) {
            recovery = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Registers the listener for this generator.
         *
         * @param value synchronous listener
         * @return this builder
         */
        public Builder listener(RandomListener value) {
            callbacks = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Returns a validated snapshot excluding callbacks.
         *
         * @return a validated snapshot excluding callbacks
         */
        public RandomConfig configuration() {
            return new RandomConfig(
                    order,
                    retries,
                    strategy,
                    timeout,
                    stats,
                    startup,
                    dynamicOverride != null ? dynamicOverride : dynamicDefault,
                    recovery);
        }

        /**
         * Returns a newly selected generator.
         *
         * @return a newly selected generator
         * @throws SiliconRandomException if no permitted source works
         */
        public SiliconRandom build() {
            return SiliconRandom.create(configuration(), callbacks);
        }
    }
}
