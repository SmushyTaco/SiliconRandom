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

package com.smushytaco.siliconrandom.internal.ffm;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.*;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.*;
import com.smushytaco.siliconrandom.report.HealthStatus;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class FaultInjectionTest {
    private static int write(MemorySegment out, int count, int value) {
        out.asSlice(0, count).fill((byte) value);
        return count;
    }

    @ParameterizedTest
    @CsvSource({"RDSEED,RDRAND", "RNDRRS,RNDR"})
    void partnerFaultAfterPartialReadResetsRecoveryAndPreservesFailure(
            Source primary, Source partner) {
        var calls = new AtomicInteger();
        var error = new IOException("simulated reader fault");
        var seen = new AtomicReference<RandomGenerationException>();
        var listener =
                new RandomListener() {
                    @Override
                    public void onFailure(@NonNull Source failed, @NonNull RandomGenerationException exception) {
                        assertEquals(partner, failed);
                        seen.set(exception);
                    }
                };
        var config =
                SiliconRandom.builder()
                        .sources(primary, partner)
                        .dynamicFallback(true)
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .recoveryPolicy(new RecoveryPolicy(128, 128, Duration.ofMinutes(1)))
                        .configuration();
        Reader first = (out, n) -> write(out, calls.getAndIncrement() == 0 ? 8 : n, 19);
        Reader second =
                (_, _) -> {
                    throw error;
                };
        var rng = TestSources.select(config, listener, s -> s == primary ? first : second);
        var target = ByteBuffer.allocateDirect(34).position(1).limit(33);
        var thrown = assertThrows(HardwareFailureException.class, () -> rng.generate(target));
        assertSame(thrown, seen.get());
        assertEquals(FailureReason.HARDWARE_FAILURE, seen.get().failureReason());
        assertFalse(seen.get().hasRetryableFailure());
        assertSame(error, thrown.getCause());
        assertEquals(1, target.position());
        assertTrue(rng.sourcesUsed().isEmpty());
        assertEquals(0, rng.statistics().bytesGenerated());
        assertEquals(1, rng.statistics().failedRequests());
        assertEquals(2, rng.statistics().hardwareAttempts()); // one word and one miss
        var report = rng.generate(target);
        assertEquals(32, report.bytesFrom(primary));
        assertEquals(0, report.bytesFrom(partner));
        for (int i = 1; i < 33; i++) assertEquals(19, target.get(i));
        assertEquals(2, calls.get());
    }

    @ParameterizedTest
    @EnumSource(
            value = OperatingSystem.class,
            names = {"LINUX", "FREEBSD"})
    void interruptBudgetResetsOnlyOnProgressAndHardErrorsStopImmediately(OperatingSystem os) {
        var calls = new AtomicInteger();
        Reader reader =
                UnixRandom.reader(
                        os,
                        (out, size) -> {
                            int index = calls.incrementAndGet();
                            if (index <= 514)
                                return index % 257 == 0 ? write(out, 1, index / 257) : -4;
                            if (index == 515) return -5;
                            return write(out, (int) size, 3);
                        });
        var config =
                SiliconRandom.builder()
                        .sources(Source.OS)
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .configuration();
        var rng = TestSources.select(config, Engine.QUIET, _ -> reader);
        var failed = ByteBuffer.allocateDirect(4);
        var error = assertThrows(NativeRandomException.class, () -> rng.generate(failed));
        assertEquals(5, error.errorCode());
        assertEquals(515, calls.get());
        assertEquals(0, failed.position());
        assertEquals(1, failed.get(0));
        assertEquals(2, failed.get(1));
        assertEquals(0, rng.statistics().bytesGenerated());
        assertArrayEquals(new byte[] {3, 3, 3}, rng.bytes(3));
        assertEquals(516, calls.get());
        assertEquals(3, rng.statistics().bytesGenerated());
    }

    @Test
    void exhaustedStallDoesNotPoisonSubsequentRequests() {
        var counter = new AtomicInteger();
        Reader preferred = (out, n) -> counter.incrementAndGet() % 5 == 0 ? write(out, n, 73) : 0;
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .maxRetries(3)
                        .retryStrategy(RetryStrategy.IMMEDIATE)
                        .retryTimeout(Duration.ofSeconds(30))
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .configuration();
        var rng =
                TestSources.select(
                        config, Engine.QUIET, s -> s == Source.RDSEED ? preferred : (_, _) -> 0);
        for (int cycle = 0; cycle < 100; cycle++) {
            assertThrows(RetryLimitExceededException.class, rng::nextLong);
            assertEquals(0x4949494949494949L, rng.nextLong());
        }
        assertEquals(100, rng.statistics().failedRequests());
        assertEquals(200, rng.statistics().generationRequests());
        assertEquals(800, rng.statistics().bytesGenerated());
        assertEquals(300, rng.statistics().hardwareRetries());
    }

    @Test
    void listenerExceptionPreservesIdentityAndLeavesNextFillUsable() {
        var failure = new IllegalStateException("simulated callback failure");
        var calls = new AtomicInteger();
        var rng =
                TestSources.select(
                        SiliconRandom.builder()
                                .sources(Source.RDSEED, Source.RDRAND)
                                .dynamicFallback(true)
                                .statistics(true)
                                .startupCheck(StartupCheck.NONE)
                                .configuration(),
                        new RandomListener() {
                            @Override
                            public void onFallback(@NonNull Source from, @NonNull Source to) {
                                throw failure;
                            }
                        },
                        source ->
                                (out, n) ->
                                        source == Source.RDSEED && calls.getAndIncrement() == 0
                                                ? 0
                                                : write(out, n, 32));
        assertSame(
                failure,
                assertThrows(IllegalStateException.class, () -> rng.generate(new byte[8])));
        assertEquals(1, rng.statistics().failedRequests());
        assertEquals(0, rng.statistics().bytesGenerated());
        assertArrayEquals(new byte[] {32, 32, 32, 32}, rng.bytes(4));
        assertEquals(2, rng.statistics().generationRequests());
        assertEquals(1, rng.statistics().failedRequests());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failureReporterPreservesBothExceptionsAndCanRethrow(boolean rethrow) {
        var original = new AtomicReference<RandomGenerationException>();
        var callback = new IllegalStateException("reporting failed");
        var listener =
                new RandomListener() {
                    @Override
                    public void onFailure(@NonNull Source source, @NonNull RandomGenerationException failure) {
                        original.set(failure);
                        if (rethrow) throw failure;
                        throw callback;
                    }
                };
        var config = SiliconRandom.builder().statistics(true).maxRetries(0).configuration();
        var engine = new Engine(Source.RDSEED, (_, _) -> 0, config, listener);
        var thrown = assertThrows(RuntimeException.class, () -> engine.word(true));
        assertInstanceOf(RetryLimitExceededException.class, original.get());
        assertSame(rethrow ? original.get() : callback, thrown);
        if (rethrow) assertEquals(0, thrown.getSuppressed().length);
        else assertArrayEquals(new Throwable[] {original.get()}, thrown.getSuppressed());
        assertEquals(1, engine.statistics().failedRequests());
    }

    @Test
    void checkedFailureFromJvmListenerKeepsOriginalCause() {
        var callback = new IOException("report failed");
        var listener =
                new RandomListener() {
                    @Override
                    public void onFailure(@NonNull Source source, @NonNull RandomGenerationException failure) {
                        // Simulate a Kotlin listener without adding Kotlin to the core test module.
                        FaultInjectionTest.<RuntimeException>propagate(callback);
                    }
                };
        var config = SiliconRandom.builder().maxRetries(0).configuration();
        var engine = new Engine(Source.RDSEED, (_, _) -> 0, config, listener);
        assertSame(callback, assertThrows(IOException.class, () -> engine.word(true)));
        assertInstanceOf(RetryLimitExceededException.class, callback.getSuppressed()[0]);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> void propagate(Throwable failure) throws T {
        throw (T) failure;
    }

    @Test
    void initializationRejectionOverridesDiscoveryOnlyForThisSelection() {
        assertTrue(Source.JDK.isAvailable());
        var recorded = new AtomicReference<SourceInfo>();
        var listener =
                new RandomListener() {
                    @Override
                    public void onSourceUnavailable(@NonNull SourceInfo info) {
                        recorded.set(info);
                    }
                };
        var config =
                SiliconRandom.builder()
                        .sources(Source.JDK, Source.OS)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var rng = TestSources.select(config, listener, source -> {
            if (source == Source.JDK)
                throw new SourceUnavailableException(source, "reader creation failed");
            return (out, n) -> write(out, n, 1);
        });
        var attempt = rng.selectionReport().attempts().getFirst();
        assertEquals(Availability.READER_INITIALIZATION_FAILED, attempt.availability());
        assertEquals(FailureReason.READER_INITIALIZATION_FAILED, attempt.failureReason().orElseThrow());
        assertEquals(FailureStage.READER_INITIALIZATION, attempt.failure().orElseThrow().stage());
        assertEquals(attempt.failure(), recorded.get().failure());
        assertFalse(attempt.retryable());
        assertEquals("reader creation failed", attempt.diagnostic().orElseThrow());
        assertEquals(Availability.READER_INITIALIZATION_FAILED, recorded.get().availability());
        assertEquals(Source.OS, rng.source());
        assertTrue(Source.JDK.isAvailable());
    }

    /** One shared native error must retain its native code and acquire only the local stage. */
    @Test
    void identicalReaderFailureIsClassifiedAtTheOperationBoundary() {
        var error = new NativeRandomException("test", 17, "unavailable");
        Reader broken = (_, _) -> { throw error; };
        var config = RandomConfig.operatingSystem();
        var startup = assertThrows(NativeRandomException.class,
                () -> TestSources.select(config, Engine.QUIET, _ -> broken));
        assertSame(error, startup.getCause());
        assertEquals(error.errorCode(), startup.errorCode());
        assertEquals(error.operation(), startup.operation());
        assertEquals(FailureStage.STARTUP_PROBE, startup.failureStage());
        assertEquals(Availability.STARTUP_PROBE_FAILED, Availability.forRejection(startup.failure()));

        var unchecked = config.toBuilder().startupCheck(StartupCheck.NONE).configuration();
        var rng = TestSources.select(unchecked, Engine.QUIET, _ -> broken);
        var health = rng.probe();
        assertEquals(FailureStage.HEALTH_PROBE, health.failure().orElseThrow().stage());
        assertEquals(error.failureReason(), health.failureReason().orElseThrow());
        assertEquals(error.getMessage(), health.diagnostic().orElseThrow());
        assertEquals(HealthStatus.FAILED, health.status());
        assertEquals(1, health.failedReads());
        assertSame(error, assertThrows(NativeRandomException.class, rng::nextLong));
        assertEquals(FailureStage.GENERATION, error.failureStage());
        var failure = error.failure();
        assertThrows(IllegalArgumentException.class, () -> Availability.forRejection(failure));
    }

    /** An aggregate keeps the original stage and specific exception for each failed candidate. */
    @Test
    void mixedRejectionStagesSurviveAggregateSelection() {
        var policy = SiliconRandom.builder().sources(Source.JDK, Source.RDSEED).maxRetries(0).configuration();
        var error = assertThrows(NoAvailableSourceException.class, () ->
                TestSources.select(policy, Engine.QUIET, candidate -> {
                    if (candidate == Source.JDK) throw new SourceUnavailableException(candidate, "reader");
                    return (_, _) -> 0;
                }));
        assertEquals(FailureStage.READER_INITIALIZATION, error.attempts().getFirst().failure().orElseThrow().stage());
        var last = error.attempts().getLast();
        assertEquals(FailureStage.STARTUP_PROBE, last.failure().orElseThrow().stage());
        assertEquals(FailureReason.RETRY_LIMIT_EXCEEDED, last.failureReason().orElseThrow());
        assertInstanceOf(RetryLimitExceededException.class, error.getSuppressed()[1]);
    }
}
