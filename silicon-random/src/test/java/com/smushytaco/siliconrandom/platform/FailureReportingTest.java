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

package com.smushytaco.siliconrandom.platform;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.NativeLibraryIntegrityException;
import com.smushytaco.siliconrandom.exception.SourceUnavailableException;
import com.smushytaco.siliconrandom.internal.ffm.PortableFallbackTest;
import com.smushytaco.siliconrandom.report.*;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.security.Security;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

/** Checks public failure semantics independently of the host CPU. */
class FailureReportingTest {
    /** No new reason may accidentally acquire retry permission. */
    @Test
    void retryPolicyAndIntegrityAgreeAcrossViews() {
        var retryable = EnumSet.of(FailureReason.NATIVE_IO_FAILED, FailureReason.PROBE_LAUNCH_FAILED,
                FailureReason.PROBE_INTERRUPTED, FailureReason.PROBE_TIMEOUT, FailureReason.PROBE_INVALID_RESULT,
                FailureReason.PROBE_AFFINITY_FAILED, FailureReason.PROBE_COVERAGE_INCOMPLETE);
        var integrity = EnumSet.of(FailureReason.NATIVE_ARCHIVE_CORRUPT, FailureReason.NATIVE_SIZE_MISMATCH,
                FailureReason.NATIVE_DIGEST_MISMATCH, FailureReason.NATIVE_DIGEST_UNAVAILABLE);
        for (var reason : FailureReason.values()) {
            if (reason == FailureReason.NO_AVAILABLE_SOURCE) continue;
            var stage = switch (reason) {
                case READER_INITIALIZATION_FAILED -> FailureStage.READER_INITIALIZATION;
                case STARTUP_CHECK_FAILED, GENERATION_FAILED, GENERATION_TIMEOUT,
                        HARDWARE_FAILURE, RETRY_LIMIT_EXCEEDED, NATIVE_RANDOM_FAILED -> FailureStage.STARTUP_PROBE;
                default -> FailureStage.DISCOVERY;
            };
            var failure = new Failure(stage, reason, "same text for every reason");
            var info = new SourceInfo(Source.RDSEED, Optional.of(failure));
            var attempt = new SelectionAttempt(Source.RDSEED, info.failure());
            var error = new SourceUnavailableException(Source.RDSEED, failure);
            assertFalse(attempt.available());
            assertFalse(info.available());
            assertEquals(reason, error.failureReason());
            assertEquals(reason, info.failureReason().orElseThrow());
            assertEquals(info.failureReason(), attempt.failureReason());
            assertEquals(info.diagnostic(), attempt.diagnostic());
            assertEquals(failure.diagnostic(), error.getMessage());
            assertEquals(retryable.contains(reason), failure.retryable(), reason.name());
            assertEquals(failure.retryable(), info.retryable());
            assertEquals(info.retryable(), attempt.retryable());
            assertEquals(info.retryable(), error.hasRetryableFailure());
            assertEquals(integrity.contains(reason), info.integrityFailure(), reason.name());
            assertEquals(info.integrityFailure(), attempt.integrityFailure());
            assertEquals(info.integrityFailure(), error.hasIntegrityFailure());
            assertEquals(stage, error.failureStage());
            assertThrows(IllegalArgumentException.class,
                    () -> new Failure(FailureStage.SELECTION, reason, "wrong stage"));
        }
    }

    /** Successful sources have no artificial failure value. */
    @Test
    void successfulDiscoveryCarriesNoFailure() {
        var info = Source.JDK.info();
        assertTrue(info.available());
        assertTrue(info.failure().isEmpty());
        assertTrue(info.failureReason().isEmpty());
        assertTrue(info.diagnostic().isEmpty());
        assertFalse(info.integrityFailure());
        assertFalse(info.retryable());
    }

    /** Isolates provider changes from the test runner and other tests. */
    @Test
    void missingDigestAndMissingDrbgAreDifferentFailures() throws Exception {
        PortableFallbackTest.run(MissingProvider.class, "--enable-native-access=ALL-UNNAMED");
    }

    /** Evaluates discovery before either service has been cached. */
    static final class MissingProvider {
        static void main() {
            Security.removeProvider("SUN");
            var jdk = Source.JDK.info();
            if (jdk.availability() != Availability.DISCOVERY_FAILED
                    || jdk.failureReason().orElseThrow() != FailureReason.JDK_DRBG_UNAVAILABLE
                    || jdk.retryable()) throw new AssertionError(jdk);
            var caps = SiliconRandom.capabilities();
            var cpu = caps.architecture() == Architecture.AARCH64 ? Source.RNDR : Source.RDRAND;
            try {
                SiliconRandom.require(cpu);
                throw new AssertionError("Accepted a helper without a digest provider");
            } catch (NativeLibraryIntegrityException failure) {
                if (failure.failureReason() != FailureReason.NATIVE_DIGEST_UNAVAILABLE
                        || !failure.hasIntegrityFailure() || caps.nativeLibraryLoaded()
                        || caps.retryCpuDiscovery()) throw failure;
            }
        }
    }

    /** Constructors must not allow a runtime error to appear as a selection rejection. */
    @Test
    void rejectsInconsistentStageAndHistory() {
        var runtime = Optional.of(new Failure(FailureStage.GENERATION, FailureReason.GENERATION_TIMEOUT, "late"));
        var success = new SelectionAttempt(Source.OS, Optional.empty());
        var rejection = new SelectionAttempt(Source.JDK, Optional.of(new Failure(
                FailureStage.DISCOVERY, FailureReason.JDK_DRBG_UNAVAILABLE, "missing")));
        var history = new SelectionReport(List.of(rejection, success));
        assertEquals(Source.OS, history.selectedSource());
        assertTrue(history.usedFallback());
        assertEquals(Source.OS.type(), new SourceInfo(Source.OS, Optional.empty()).type());
        assertThrows(IllegalArgumentException.class, () -> new SelectionAttempt(Source.OS, runtime));
        assertThrows(IllegalArgumentException.class, () -> new SourceInfo(Source.OS, runtime));
        var time = Instant.EPOCH;
        assertThrows(IllegalArgumentException.class,
                () -> new HealthReport(Source.OS, time, 0, 1, Duration.ZERO, runtime));
        for (var invalid : List.of(List.<SelectionAttempt>of(), List.of(rejection), List.of(success, rejection),
                List.of(success, success), List.of(rejection, rejection, success)))
            assertThrows(IllegalArgumentException.class, () -> new SelectionReport(invalid));
    }

    /** A signed overflow or a negative contribution must not hide an invalid byte count. */
    @Test
    void validatesByteTotals() {
        for (var invalid : List.of(Map.of(Source.OS, 1L), Map.of(Source.OS, -1L, Source.JDK, 1L),
                Map.of(Source.OS, Long.MAX_VALUE, Source.JDK, Long.MAX_VALUE, Source.RNDR, 2L))) {
            assertThrows(IllegalArgumentException.class,
                    () -> new GenerationReport(0, invalid, 0, 0, 0, 0, Duration.ZERO));
            assertThrows(IllegalArgumentException.class,
                    () -> new RandomStatistics(true, 0, 0, 0, 0, 0, Duration.ZERO, 0, 0, invalid));
        }
    }

    /** The two record components determine all metadata, including for unavailable sources. */
    @Test
    void sourceMetadataIsIndependentOfAvailability() {
        assertEquals(List.of("source", "failure"), Arrays.stream(SourceInfo.class.getRecordComponents())
                .map(RecordComponent::getName).toList());
        var failure = new Failure(FailureStage.READER_INITIALIZATION,
                FailureReason.READER_INITIALIZATION_FAILED, "unavailable");
        for (var source : Source.values()) {
            var backend = source == Source.JDK ? Backend.JCA : Backend.FFM;
            int bits = switch (source) {
                case RDSEED, RDRAND, RNDRRS, RNDR -> 64;
                case JDK, OS -> 0;
            };
            assertEquals(backend, source.backend());
            assertEquals(bits, source.nativeWordSize());
            assertEquals(backend == Backend.FFM, source.requiresNativeAccess());
            for (var info : List.of(new SourceInfo(source, Optional.empty()),
                    new SourceInfo(source, Optional.of(failure)), source.info())) {
                assertEquals(backend, info.backend());
                assertEquals(bits, info.nativeWordSize());
                assertEquals(source.type(), info.type());
                assertEquals(bits > 0, info.hardwareBacked());
            }
        }
    }

    /** Health probes cannot fail during discovery or native helper verification. */
    @Test
    void healthReportsOmitDiscoveryFlags() {
        for (String flag : List.of("retryable", "integrityFailure"))
            assertThrows(NoSuchMethodException.class, () -> HealthReport.class.getMethod(flag));
    }
}
