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

import kotlin.random.Random

/**
 * Adapt this instance for Kotlin's sampling and collection operations.
 *
 * Each double sample uses one 64-bit draw from this generator. Kotlin applies the bounds
 * for its range overloads and rejects invalid ranges before requesting any input.
 *
 * Array fills use the generator's array overloads. The JDK backend fills whole arrays
 * directly and copies partial ranges through bounded temporary arrays that it clears after use.
 * If generation fails, the allocating `nextBytes(size)` overload clears its abandoned array.
 * A caller-supplied array can contain partial output on failure. Discard the requested range.
 */
public fun SiliconRandom.asKotlinRandom(): Random = object : Random() {
    override fun nextBits(bitCount: Int): Int {
        require(bitCount in 0..32)
        return if (bitCount == 0) 0 else this@asKotlinRandom.nextInt() ushr (32 - bitCount)
    }

    override fun nextLong(): Long = this@asKotlinRandom.nextLong()

    override fun nextDouble(): Double = this@asKotlinRandom.nextDouble()

    override fun nextBytes(size: Int): ByteArray {
        // Preserve Random's exception type while delegating cleanup to the core.
        if (size < 0) throw NegativeArraySizeException(size.toString())
        return this@asKotlinRandom.bytes(size)
    }

    override fun nextBytes(array: ByteArray, fromIndex: Int, toIndex: Int): ByteArray {
        require(fromIndex in 0..toIndex && toIndex <= array.size)
        this@asKotlinRandom.nextBytes(array, fromIndex, toIndex - fromIndex)
        return array
    }
}
