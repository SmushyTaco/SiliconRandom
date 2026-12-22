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

package com.smushytaco.siliconrandom.kotlin

import com.smushytaco.siliconrandom.SiliconRandom
import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.SourceType
import com.smushytaco.siliconrandom.config.RandomConfig
import com.smushytaco.siliconrandom.config.RecoveryPolicy
import com.smushytaco.siliconrandom.config.RetryStrategy
import com.smushytaco.siliconrandom.config.StartupCheck
import com.smushytaco.siliconrandom.exception.UnsupportedArchitectureException
import com.smushytaco.siliconrandom.platform.Architecture

import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class ExtensionTest {
    @Test fun optionalCreationHonorsTheRequestedSource() {
        val incompatible = if (SiliconRandom.capabilities().architecture() == Architecture.AARCH64)
            Source.RDRAND else Source.RNDR
        repeat(2) { assertNull(incompatible.createOrNull()) }
        assertFailsWith<UnsupportedArchitectureException> { SiliconRandom.require(incompatible) }
        val first = assertNotNull(Source.JDK.createOrNull())
        assertEquals(Source.JDK, first.source)
        assertNotSame(first, assertNotNull(Source.JDK.createOrNull()))
    }

    @Test fun sharedReportKeepsGeneratorStateIndependent() {
        fun create() = siliconRandom {
            sources(Source.JDK)
            statistics = true
        }
        val first = create()
        val second = create()
        assertSame(first.selectionReport(), second.selectionReport())
        val capabilities = SiliconRandom.capabilities()
        if (capabilities.nativeLibraryLoaded()) assertFalse(capabilities.retryCpuDiscovery())
        first.nextLong()
        assertEquals(1L, first.statistics.generationRequests())
        assertEquals(0L, second.statistics.generationRequests())
        assertTrue(second.sourcesUsed.isEmpty())
    }

    @Test fun reportAndRecoveryConfiguration() {
        val policy = RecoveryPolicy.builder().initialBytes(16).maximumBytes(64)
            .maximumDelay(java.time.Duration.ofMillis(2)).build()
        val rng = siliconRandom {
            recoveryPolicy = policy
            startupCheck = StartupCheck.EXTENDED
            sources(Source.JDK)
        }
        assertEquals(policy, rng.configuration().recoveryPolicy())
        assertEquals(StartupCheck.EXTENDED, rng.configuration().startupCheck())
        assertEquals(17L, rng.generate(ByteArray(17)).bytesFrom(Source.JDK))
    }

    /** Kotlin handles the bounds while the core supplies one word per double. */
    @Test fun adapterDoublesUseOneWordPerSample() {
        val generator = siliconRandom {
            sources(Source.JDK)
            statistics = true
        }
        val adapter = generator.asKotlinRandom()
        assertFailsWith<IllegalArgumentException> { adapter.nextDouble(0.0) }
        assertFailsWith<IllegalArgumentException> { adapter.nextDouble(2.0, 2.0) }
        assertEquals(0L, generator.statistics.generationRequests())
        repeat(64) {
            assertTrue(adapter.nextDouble() in 0.0..<1.0)
            assertTrue(adapter.nextDouble(7.0) in 0.0..<7.0)
            assertTrue(adapter.nextDouble(-11.0, 12.0) in -11.0..<12.0)
        }
        assertEquals(192L, generator.statistics.generationRequests())
        assertEquals(192L * Long.SIZE_BYTES, generator.statistics.bytesGenerated())
    }

    @Test fun adapterPreservesSizeAndDestinationContracts() {
        val adapter = SiliconRandom.jdk().asKotlinRandom()
        assertFailsWith<NegativeArraySizeException> { adapter.nextBytes(-1) }
        assertTrue(adapter.nextBytes(0).isEmpty())
        assertEquals(32, adapter.nextBytes(32).size)
        val destination = ByteArray(19) { 7 }
        assertSame(destination, adapter.nextBytes(destination, 1, 18))
        assertEquals(7.toByte(), destination.first())
        assertEquals(7.toByte(), destination.last())
    }

    @Test fun selectionPolicies() {
        assertEquals(RandomConfig.defaults(), siliconRandom().configuration())
        val rng = siliconRandom {
            maxRetries = 3
            statistics = true
            fast()
        }
        val expected = RandomConfig.fast().toBuilder().maxRetries(3).statistics(true).configuration()
        assertEquals(expected, rng.configuration())
    }

    @Test fun dynamicFallbackAndSourceUsage() {
        val rng = siliconRandom {
            dynamicFallback = false
            statistics = true
        }
        assertFalse(rng.configuration().dynamicFallback())
        assertEquals(rng.source, rng.preferredSource)
        assertEquals(rng.source, rng.activeSource)
        assertTrue(rng.sourcesUsed.isEmpty())
        assertEquals(setOf(rng.source), rng.nextBytesWithSources(ByteArray(8)))
        assertEquals(setOf(rng.source), rng.sourcesUsed)
        assertEquals(8L, rng.statistics.bytesFrom(rng.source))
        val scope = SiliconRandomScope(RandomConfig.defaults())
        scope.sources(Source.RDSEED, Source.RDRAND)
        assertFalse(scope.dynamicFallback)
        scope.dynamicFallback = true
        assertTrue(scope.dynamicFallback)
    }

    @Test fun builderAndMetadata() {
        val rng = siliconRandom {
            sources(Source.JDK)
            retryStrategy = RetryStrategy.YIELD
            retryTimeout = 100.milliseconds
            maxRetries = 2
            statistics = true
            startupCheck = StartupCheck.NONE
        }
        val value: Source = rng.source
        assertEquals(Source.JDK, value)
        assertFalse(rng.hardwareBacked)
        assertFalse(rng.usedFallback)
        assertEquals(SourceType.JVM, rng.sourceType)
        assertNotNull(Source.JDK.createOrNull())
        assertEquals(100L, rng.configuration().retryTimeout().toMillis())
        rng.nextLong()
        assertEquals(1L, rng.statistics.generationRequests())
    }

    @OptIn(ExperimentalUnsignedTypes::class)
    @Test fun unsignedRangesAndAdapter() {
        val rng = SiliconRandom.jdk()
        assertEquals(7, rng.nextInt(7..7))
        assertEquals(Long.MAX_VALUE, rng.nextLong(Long.MAX_VALUE..Long.MAX_VALUE))
        assertEquals(UInt.MAX_VALUE, rng.nextUInt(UInt.MAX_VALUE..UInt.MAX_VALUE))
        assertEquals(ULong.MAX_VALUE, rng.nextULong(ULong.MAX_VALUE..ULong.MAX_VALUE))
        assertEquals(15, rng.ubytes(15).size)
        assertFailsWith<IllegalArgumentException> { rng.nextInt(IntRange.EMPTY) }
        assertEquals(0, rng.asKotlinRandom().nextBits(0))
        assertEquals((1..25).toList(), (1..25).shuffled(rng.asKotlinRandom()).sorted())
    }
}
