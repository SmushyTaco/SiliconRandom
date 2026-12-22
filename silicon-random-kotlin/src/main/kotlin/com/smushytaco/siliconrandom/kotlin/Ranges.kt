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

import kotlin.random.nextInt
import kotlin.random.nextLong

/** Uniform integer from the nonempty inclusive [range]. */
public fun SiliconRandom.nextInt(range: IntRange): Int = asKotlinRandom().nextInt(range)

/** Uniform long from the nonempty inclusive [range]. */
public fun SiliconRandom.nextLong(range: LongRange): Long = asKotlinRandom().nextLong(range)
