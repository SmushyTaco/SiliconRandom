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
@file:OptIn(ExperimentalUnsignedTypes::class)

package com.smushytaco.siliconrandom.kotlin

import com.smushytaco.siliconrandom.SiliconRandom

import kotlin.random.nextUInt
import kotlin.random.nextULong

/** A uniformly sampled unsigned byte. */
public fun SiliconRandom.nextUByte(): UByte = nextByte().toUByte()

/** A uniformly sampled unsigned short. */
public fun SiliconRandom.nextUShort(): UShort = nextShort().toUShort()

/** A uniformly sampled unsigned integer. */
public fun SiliconRandom.nextUInt(): UInt = nextInt().toUInt()

/** A uniformly sampled unsigned integer from the inclusive [range]. */
public fun SiliconRandom.nextUInt(range: UIntRange): UInt = asKotlinRandom().nextUInt(range)

/** A uniformly sampled unsigned long. */
public fun SiliconRandom.nextULong(): ULong = nextLong().toULong()

/** A uniformly sampled unsigned long from the inclusive [range]. */
public fun SiliconRandom.nextULong(range: ULongRange): ULong = asKotlinRandom().nextULong(range)

/** Generate [size] bytes and return an unsigned view. An abandoned array is cleared on failure. */
public fun SiliconRandom.ubytes(size: Int): UByteArray = bytes(size).asUByteArray()
