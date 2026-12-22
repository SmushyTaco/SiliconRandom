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

import com.smushytaco.siliconrandom.SiliconRandom
import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.SourceType
import com.smushytaco.siliconrandom.report.RandomStatistics

/** Source selected at creation. */
public val SiliconRandom.source: Source get() = source()

/** Source preferred during generation, including after recovery. */
public val SiliconRandom.preferredSource: Source get() = preferredSource()

/** Currently active source across all threads. */
public val SiliconRandom.activeSource: Source get() = activeSource()

/** Sources contributing to completed requests, excluding probes. */
public val SiliconRandom.sourcesUsed: Set<Source> get() = sourcesUsed()

/** Classification of the source selected at startup. */
public val SiliconRandom.sourceType: SourceType get() = sourceType()

/** Whether each read uses a CPU instruction directly. */
public val SiliconRandom.hardwareBacked: Boolean get() = isHardwareBacked

/** Whether selection rejected the first choice. */
public val SiliconRandom.usedFallback: Boolean get() = usedFallback()

/** Snapshot of the request counters. */
public val SiliconRandom.statistics: RandomStatistics get() = statistics()

/**
 * Creates a generator for this source alone. Known discovery failures return null immediately.
 * Available sources still run the normal startup check.
 *
 * @return the requested generator, or null if discovery, creation or startup sampling fails
 * @see SiliconRandom.tryCreate
 */
public fun Source.createOrNull(): SiliconRandom? = SiliconRandom.tryCreate(this).orElse(null)
