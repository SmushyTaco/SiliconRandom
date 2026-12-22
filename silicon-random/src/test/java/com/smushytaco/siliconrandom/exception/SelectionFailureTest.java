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

package com.smushytaco.siliconrandom.exception;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.internal.ffm.PortableFallbackTest;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.*;
import com.smushytaco.siliconrandom.report.SelectionAttempt;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Tests optional, strict and ordered selection independently of host instruction support. */
class SelectionFailureTest {
    private static List<Source> incompatible() {
        return SiliconRandom.capabilities().architecture() == Architecture.AARCH64
                ? List.of(Source.RDSEED, Source.RDRAND)
                : List.of(Source.RNDRRS, Source.RNDR);
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void optionalRejectionPreservesStrictDiagnosticsAndFreshSuccessfulGenerators() {
        for (var source : incompatible()) {
            assertTrue(SiliconRandom.tryCreate(source).isEmpty());
            assertTrue(SiliconRandom.tryCreate(source).isEmpty());
            var error = assertThrows(UnsupportedArchitectureException.class,
                    () -> SiliconRandom.require(source));
            assertEquals(source, error.source());
        }
        var first = SiliconRandom.tryCreate(Source.JDK).orElseThrow();
        var second = SiliconRandom.tryCreate(Source.JDK).orElseThrow();
        assertEquals(Source.JDK, first.source());
        assertNotSame(first, second);
        assertThrows(NullPointerException.class, () -> SiliconRandom.tryCreate(null));
    }

    @Test
    void optionalCreationStillHandlesFailureAfterSuccessfulDiscovery() throws Exception {
        PortableFallbackTest.run(ProviderProbe.class);
    }

    /** Removing the provider in a child JVM leaves the test runner's providers untouched. */
    static final class ProviderProbe {
        static void main() {
            if (!Source.JDK.isAvailable()) throw new AssertionError("Expected SUN DRBG");
            java.security.Security.removeProvider("SUN");
            if (!Source.JDK.isAvailable() || SiliconRandom.tryCreate(Source.JDK).isPresent())
                throw new AssertionError("Cached discovery bypassed reader construction");
            try {
                SiliconRandom.require(Source.JDK);
                throw new AssertionError("Strict selection ignored the missing provider");
            } catch (SourceUnavailableException expected) {
                if (expected.source() != Source.JDK
                        || expected.failureReason() != FailureReason.READER_INITIALIZATION_FAILED
                        || expected.hasRetryableFailure()) throw expected;
            }
        }
    }

    @Test
    void successfulFallbackReportsOrderedRejectionsWithoutLosingDiagnostics() {
        var wrong = incompatible();
        var notices = new ArrayList<SourceInfo>();
        var events = new ArrayList<Source>();
        var listener = new RandomListener() {
            @Override
            public void onSourceUnavailable(@NonNull SourceInfo info) {
                notices.add(info);
                events.add(info.source());
            }

            @Override
            public void onSourceSelected(@NonNull Source source) {
                events.add(source);
            }
        };
        var rng = SiliconRandom.builder()
                .sources(wrong.getFirst(), wrong.getLast(), Source.JDK)
                .listener(listener)
                .build();
        assertEquals(List.of(wrong.getFirst(), wrong.getLast(), Source.JDK), events);
        assertTrue(rng.usedFallback());
        assertEquals(Source.JDK, rng.source());
        var attempts = rng.selectionReport().attempts();
        assertEquals(3, attempts.size());
        for (int i = 0; i < wrong.size(); i++) {
            var source = wrong.get(i);
            var rejected = notices.get(i);
            assertEquals(Availability.UNSUPPORTED_ARCHITECTURE, rejected.availability());
            assertEquals(source.info(), rejected);
            assertEquals(FailureReason.UNSUPPORTED_ARCHITECTURE, rejected.failureReason().orElseThrow());
            assertFalse(rejected.retryable());
            assertEquals(new SelectionAttempt(source, rejected.failure()),
                    attempts.get(i));
            assertFalse(SiliconRandom.availableSources().contains(source));
            assertFalse(SiliconRandom.capabilities().hardwareSources().contains(source));
        }
        assertEquals(Availability.AVAILABLE, attempts.getLast().availability());
        assertTrue(attempts.getLast().available());
        assertTrue(attempts.getLast().failure().isEmpty());
        assertTrue(attempts.getLast().diagnostic().isEmpty());
        rng.nextLong();
    }

    @Test
    void totalFailureCreatesFreshExceptionsInCandidateOrder() {
        var wrong = incompatible();
        var config = SiliconRandom.builder().sources(wrong).configuration();
        var first = assertThrows(NoAvailableSourceException.class, () -> SiliconRandom.create(config));
        var second = assertThrows(NoAvailableSourceException.class, () -> SiliconRandom.create(config));
        assertEquals(wrong.size(), first.getSuppressed().length);
        assertEquals(FailureStage.SELECTION, first.failureStage());
        assertEquals(FailureReason.NO_AVAILABLE_SOURCE, first.failureReason());
        assertEquals(SiliconRandomException.class, NoAvailableSourceException.class.getSuperclass());
        var attempts = first.attempts();
        assertEquals(wrong, attempts.stream().map(SelectionAttempt::source).toList());
        assertThrows(UnsupportedOperationException.class, attempts::clear);
        first.addSuppressed(new NativeLibraryLoadException(Source.RDSEED,
                new Failure(FailureStage.DISCOVERY, FailureReason.NATIVE_IO_FAILED, "unrelated")));
        first.addSuppressed(new NativeLibraryIntegrityException(Source.RDRAND,
                new Failure(FailureStage.DISCOVERY, FailureReason.NATIVE_SIZE_MISMATCH, "unrelated")));
        assertFalse(first.hasRetryableFailure());
        assertFalse(first.hasIntegrityFailure());
        assertEquals(attempts, first.attempts());
        for (int i = 0; i < wrong.size(); i++) {
            var source = wrong.get(i);
            var pinned = assertThrows(UnsupportedArchitectureException.class,
                    () -> SiliconRandom.require(source));
            var failure = assertInstanceOf(UnsupportedArchitectureException.class, first.getSuppressed()[i]);
            assertEquals(source, failure.source());
            assertEquals(pinned.getMessage(), failure.getMessage());
            assertEquals(failure.failure(), attempts.get(i).failure().orElseThrow());
            assertEquals(FailureStage.DISCOVERY, failure.failureStage());
            assertNotSame(failure, second.getSuppressed()[i]);
            assertNotSame(failure, pinned);
        }
    }

    @Test
    void rejectionListenerCanStopSelectionImmediately() {
        var stop = new IllegalStateException("stop selection");
        var listener = new RandomListener() {
            @Override
            public void onSourceUnavailable(@NonNull SourceInfo info) {
                throw stop;
            }
        };
        var builder = SiliconRandom.builder().sources(incompatible().getFirst(), Source.JDK)
                .listener(listener);
        assertSame(stop, assertThrows(IllegalStateException.class, builder::build));
    }

    /** Flags summarize every candidate even when the caller catches the common base. */
    @Test
    void mixedRejectionsAreIndependentOfOrderAndAggregateReason() {
        var integrity = new NativeLibraryIntegrityException(Source.RDSEED,
                new Failure(FailureStage.DISCOVERY, FailureReason.NATIVE_DIGEST_MISMATCH, "digest"));
        var retryable = new NativeLibraryLoadException(Source.RDRAND,
                new Failure(FailureStage.DISCOVERY, FailureReason.NATIVE_IO_FAILED, "I/O"));
        var ordinary = new SourceUnavailableException(Source.JDK, "reader");
        for (var failures : List.of(List.of(ordinary, retryable, integrity), List.of(integrity, ordinary, retryable))) {
            SiliconRandomException error = new NoAvailableSourceException(failures);
            assertTrue(error.hasIntegrityFailure());
            assertTrue(error.hasRetryableFailure());
            assertEquals(FailureReason.NO_AVAILABLE_SOURCE, error.failureReason());
            assertFalse(error.failure().integrityFailure());
            assertFalse(error.failure().retryable());
        }
    }
}
