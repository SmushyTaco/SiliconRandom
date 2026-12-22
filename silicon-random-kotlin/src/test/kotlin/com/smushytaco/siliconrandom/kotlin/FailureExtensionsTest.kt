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
import com.smushytaco.siliconrandom.exception.NativeLibraryIntegrityException
import com.smushytaco.siliconrandom.exception.NativeLibraryLoadException
import com.smushytaco.siliconrandom.exception.NoAvailableSourceException
import com.smushytaco.siliconrandom.exception.UnsupportedArchitectureException
import com.smushytaco.siliconrandom.platform.*
import kotlin.test.*

/** Verifies the nullable Kotlin views of the structured Java failure API. */
class FailureExtensionsTest {
    /** Ordered fallback and strict selection expose the same reason. */
    @Test
    fun fallbackAndStrictSelectionPreserveTheReason() {
        val wrong = if (SiliconRandom.capabilities().architecture() == Architecture.AARCH64)
            Source.RDRAND else Source.RNDR
        val info = wrong.info()
        val rng = siliconRandom { sources(wrong, Source.JDK) }
        val report = rng.selectionReport()
        assertTrue(report.usedFallback)
        assertEquals(Source.JDK, report.selectedSource)
        assertEquals(listOf(wrong, Source.JDK), rng.configuration().sources)
        assertEquals(rng.configuration().startupCheck(), rng.configuration().startupCheck)
        assertEquals(wrong.type(), info.type)
        val attempts = report.attempts()
        val rejected = attempts.first()
        val error = assertFailsWith<UnsupportedArchitectureException> { SiliconRandom.require(wrong) }
        assertEquals(wrong, error.source)
        assertEquals(FailureStage.DISCOVERY, info.failureStageOrNull)
        assertEquals(error.failureStage, rejected.failureStageOrNull)
        assertNull(attempts.last().failureStageOrNull)
        assertFalse(info.available)
        assertEquals(FailureReason.UNSUPPORTED_ARCHITECTURE, info.failureReasonOrNull)
        assertEquals(info.failureOrNull, rejected.failureOrNull)
        assertEquals(info.diagnosticOrNull, rejected.diagnosticOrNull)
        assertEquals(error.failure, rejected.failureOrNull)
        assertEquals(error.failureReason, rejected.failureReasonOrNull)
        assertFalse(error.failure.retryable || error.failure.integrityFailure)
        assertFalse(error.hasRetryableFailure || info.retryable || rejected.retryable)
        assertFalse(error.hasIntegrityFailure || info.integrityFailure || rejected.integrityFailure)
        assertTrue(attempts.last().available)
        assertNull(attempts.last().failureOrNull)
        assertNull(Source.JDK.info().failureReasonOrNull)
    }

    /** Aggregate rejections and health samples expose typed details without parsing text. */
    @Test
    fun aggregateAndHealthViews() {
        val wrong = if (SiliconRandom.capabilities().architecture() == Architecture.AARCH64)
            listOf(Source.RDSEED, Source.RDRAND) else listOf(Source.RNDRRS, Source.RNDR)
        val error = assertFailsWith<NoAvailableSourceException> {
            siliconRandom { sources(wrong.first(), wrong.last()) }
        }
        assertEquals(FailureStage.SELECTION, error.failureStage)
        assertEquals(wrong, error.attempts.map { it.source })
        assertTrue(error.attempts.all { it.failureStageOrNull == FailureStage.DISCOVERY })
        val report = SiliconRandom.jdk().probe()
        assertEquals(report.status(), report.status)
        assertNull(report.failureOrNull)
        assertNull(report.failureReasonOrNull)
        assertNull(report.failureStageOrNull)
        assertNull(report.diagnosticOrNull)
        assertFalse(error.hasRetryableFailure || error.hasIntegrityFailure)
    }

    /** Kotlin exposes both aggregate flags independently of the aggregate's own reason. */
    @Test
    fun mixedRejectionsAndSourceMetadata() {
        val integrity = NativeLibraryIntegrityException(
            Source.RDSEED, Failure(FailureStage.DISCOVERY, FailureReason.NATIVE_SIZE_MISMATCH, "size")
        )
        val retryable = NativeLibraryLoadException(
            Source.RDRAND, Failure(FailureStage.DISCOVERY, FailureReason.NATIVE_IO_FAILED, "I/O")
        )
        val error = NoAvailableSourceException(listOf(integrity, retryable))
        assertTrue(error.hasIntegrityFailure && error.hasRetryableFailure)
        assertFalse(error.failure.integrityFailure || error.failure.retryable)
        assertEquals(Backend.JCA, Source.JDK.backend)
        assertEquals(0, Source.OS.nativeWordSize)
        assertEquals(Backend.FFM, Source.RDSEED.info().backend)
        assertEquals(64, Source.RDSEED.nativeWordSize)
        for (source in Source.entries) {
            val info = source.info()
            assertEquals(source.backend, info.backend)
            assertEquals(source.nativeWordSize, info.nativeWordSize)
        }
    }
}
