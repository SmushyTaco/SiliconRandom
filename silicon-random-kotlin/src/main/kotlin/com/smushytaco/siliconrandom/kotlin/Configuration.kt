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

@file:JvmName("ExtensionsKt")
@file:JvmMultifileClass

package com.smushytaco.siliconrandom.kotlin

import com.smushytaco.siliconrandom.Capabilities
import com.smushytaco.siliconrandom.SiliconRandom
import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.config.RandomConfig
import com.smushytaco.siliconrandom.config.RecoveryPolicy
import com.smushytaco.siliconrandom.config.RetryStrategy
import com.smushytaco.siliconrandom.config.StartupCheck
import com.smushytaco.siliconrandom.listener.RandomListener
import com.smushytaco.siliconrandom.report.SelectionReport

import kotlin.time.Duration
import kotlin.time.toJavaDuration
import kotlin.time.toKotlinDuration

/**
 * Mutable receiver for [siliconRandom]. Values are validated when the block completes.
 * A listener can be called from multiple generation threads.
 */
public class SiliconRandomScope internal constructor(defaults: RandomConfig) {
    private val builder = defaults.toBuilder()

    /** Maximum retry rounds per uninterrupted hardware stall, including paired reads in each round. */
    public var maxRetries: Int = defaults.maxRetries()

    /** Waiting policy between attempts. */
    public var retryStrategy: RetryStrategy = defaults.retryStrategy()

    /**
     * Per-stall budget including retry and transition callbacks after a stall is detected.
     * Running callbacks are never interrupted.
     */
    public var retryTimeout: Duration = defaults.retryTimeout().toKotlinDuration()

    /**
     * Enables cumulative counters. Backend transitions are recorded even if a listener
     * aborts the request before all notifications are delivered.
     */
    public var statistics: Boolean = defaults.statisticsEnabled()

    /** Startup read policy. Extended checks detect stalls and runs of identical words. */
    public var startupCheck: StartupCheck = defaults.startupCheck()

    /** Limits the byte and time intervals between recovery probes. */
    public var recoveryPolicy: RecoveryPolicy = defaults.recoveryPolicy()

    /**
     * Optional synchronous observer of selection, transitions, retries and failures. Exceptions
     * propagate. If failure reporting throws, the original failure is suppressed on that exception
     * when possible.
     */
    public var listener: RandomListener? = null

    /** Select [first] followed by [alternatives], in order. */
    public fun sources(first: Source, vararg alternatives: Source) {
        builder.sources(first, *alternatives)
    }

    /** Restrict selection to CPU instructions, preferring RDSEED and RNDRRS. */
    public fun hardwareOnly() { builder.hardwareOnly() }

    /** Permit only RDSEED and RNDRRS. */
    public fun freshEntropyOnly() { builder.freshEntropyOnly() }

    /** Prefer RDRAND and RNDR for bulk output, followed by the OS and JDK. */
    public fun fast() { builder.fast() }

    /** Allow temporary CPU fallback within the selected instruction pairs. */
    public var dynamicFallback: Boolean
        get() = builder.configuration().dynamicFallback()
        set(value) { builder.dynamicFallback(value) }

    /** Apply the configured source and retry policies. */
    internal fun build(): SiliconRandom {
        builder.maxRetries(maxRetries)
            .retryStrategy(retryStrategy).retryTimeout(retryTimeout.toJavaDuration())
            .statistics(statistics).startupCheck(startupCheck).recoveryPolicy(recoveryPolicy)
        listener?.let(builder::listener)
        return builder.build()
    }
}

/**
 * Create a generator using [configuration] or the default order preferring RDSEED and RNDRRS.
 * Each call runs its own configured startup checks and callbacks. A successful first choice can
 * share an immutable [SelectionReport] with other generators.
 *
 * After resolving a CPU helper I/O failure or an inconclusive Windows ARM64 probe, call [Capabilities.retryCpuDiscovery]
 * on the instance returned by [SiliconRandom.capabilities] and create a new generator.
 * Existing generators keep their selection and runtime state.
 */
public fun siliconRandom(configuration: SiliconRandomScope.() -> Unit = {}): SiliconRandom =
    SiliconRandomScope(RandomConfig.defaults()).apply(configuration).build()

/** Ordered, immutable source preferences. */
public val RandomConfig.sources: List<Source> get() = sources()

/** Maximum retry rounds per uninterrupted stall. */
public val RandomConfig.maxRetries: Int get() = maxRetries()

/** Waiting policy between attempts. */
public val RandomConfig.retryStrategy: RetryStrategy get() = retryStrategy()

/** Per-stall budget in the original Java duration representation. */
public val RandomConfig.retryTimeout: java.time.Duration get() = retryTimeout()

/** Whether cumulative statistics are enabled. */
public val RandomConfig.statisticsEnabled: Boolean get() = statisticsEnabled()

/** Checks performed before selecting a candidate. */
public val RandomConfig.startupCheck: StartupCheck get() = startupCheck()

/** Whether paired hardware fallback is enabled. */
public val RandomConfig.dynamicFallback: Boolean get() = dynamicFallback()

/** Spacing between probes of the preferred instruction. */
public val RandomConfig.recoveryPolicy: RecoveryPolicy get() = recoveryPolicy()

/** Candidate accepted during initial selection. */
public val SelectionReport.selectedSource: Source get() = selectedSource()

/** Whether an earlier candidate failed during selection. */
public val SelectionReport.usedFallback: Boolean get() = usedFallback()
