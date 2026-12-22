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

import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.SourceType
import com.smushytaco.siliconrandom.exception.NoAvailableSourceException
import com.smushytaco.siliconrandom.exception.SiliconRandomException
import com.smushytaco.siliconrandom.exception.SourceException
import com.smushytaco.siliconrandom.platform.*
import com.smushytaco.siliconrandom.report.HealthReport
import com.smushytaco.siliconrandom.report.HealthStatus
import com.smushytaco.siliconrandom.report.SelectionAttempt

/** Integration layer for the source, independent of current availability. */
public val Source.backend: Backend get() = backend()

/** Hardware word size in bits, or zero for a byte-oriented source. */
public val Source.nativeWordSize: Int get() = nativeWordSize()

/** Integration layer defined by the source in this snapshot. */
public val SourceInfo.backend: Backend get() = backend()

/** Hardware word size in bits, or zero for a byte-oriented source. */
public val SourceInfo.nativeWordSize: Int get() = nativeWordSize()

/** Whether this backend is available. */
public val SourceInfo.available: Boolean get() = available()

/** Structured failure, or null on success. */
public val SourceInfo.failureOrNull: Failure? get() = failure().orElse(null)

/** Stable reason for rejection, or null on success. */
public val SourceInfo.failureReasonOrNull: FailureReason? get() = failureOrNull?.reason

/** Human-readable diagnostic, or null on success. */
public val SourceInfo.diagnosticOrNull: String? get() = failureOrNull?.diagnostic

/** Whether this reason permits explicit CPU rediscovery. */
public val SourceInfo.retryable: Boolean get() = retryable()

/** Whether a native helper failed verification. */
public val SourceInfo.integrityFailure: Boolean get() = integrityFailure()

/** Whether this candidate was selected. */
public val SelectionAttempt.available: Boolean get() = available()

/** Structured failure, or null on success. */
public val SelectionAttempt.failureOrNull: Failure? get() = failure().orElse(null)

/** Stable reason for rejection, or null on success. */
public val SelectionAttempt.failureReasonOrNull: FailureReason? get() = failureOrNull?.reason

/** Human-readable diagnostic, or null on success. */
public val SelectionAttempt.diagnosticOrNull: String? get() = failureOrNull?.diagnostic

/** Whether this reason permits explicit CPU rediscovery. */
public val SelectionAttempt.retryable: Boolean get() = retryable()

/** Whether a native helper failed verification. */
public val SelectionAttempt.integrityFailure: Boolean get() = integrityFailure()

/** Details captured when this exception was created. */
public val SiliconRandomException.failure: Failure get() = failure()

/** Machine-readable reason for this exception. */
public val SiliconRandomException.failureReason: FailureReason get() = failureReason()

/** Whether this exception or any rejected candidate permits explicit CPU rediscovery. */
public val SiliconRandomException.hasRetryableFailure: Boolean get() = hasRetryableFailure()

/** Whether native helper verification failed for this source or any rejected candidate. */
public val SiliconRandomException.hasIntegrityFailure: Boolean get() = hasIntegrityFailure()

/** Operation that rejected this source, or null if available. */
public val SourceInfo.failureStageOrNull: FailureStage? get() = failureOrNull?.stage

/** Operation that rejected this candidate, or null if selected. */
public val SelectionAttempt.failureStageOrNull: FailureStage? get() = failureOrNull?.stage

/** Backend exception details. Hardware misses alone have no exception. */
public val HealthReport.failureOrNull: Failure? get() = failure().orElse(null)

/** Machine-readable reason for the terminal error, if any. */
public val HealthReport.failureReasonOrNull: FailureReason? get() = failureOrNull?.reason

/** Operation that failed, or null if there was no backend error. */
public val HealthReport.failureStageOrNull: FailureStage? get() = failureOrNull?.stage

/** Human-readable backend diagnostic, if any. */
public val HealthReport.diagnosticOrNull: String? get() = failureOrNull?.diagnostic

/** Stage captured when the exception occurred. */
public val SiliconRandomException.failureStage: FailureStage get() = failureStage()

/** The affected mechanism for a single-source exception. */
public val SourceException.source: Source get() = source()

/** All rejected candidates in the order they were tried. */
public val NoAvailableSourceException.attempts: List<SelectionAttempt> get() = attempts()

/** Output category derived from the source. */
public val SourceInfo.type: SourceType get() = type()

/** Operational status derived from the samples and any terminal error. */
public val HealthReport.status: HealthStatus get() = status()

/** Whether the reason permits explicit CPU rediscovery. */
public val Failure.retryable: Boolean get() = retryable()

/** Whether native helper verification failed. */
public val Failure.integrityFailure: Boolean get() = integrityFailure()
