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

package com.smushytaco.siliconrandom.internal;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.HardwareFailureException;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.exception.RetryLimitExceededException;
import com.smushytaco.siliconrandom.exception.UnsupportedInstructionException;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.FailureStage;
import com.smushytaco.siliconrandom.report.HealthStatus;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DynamicFallbackTest {
    private static final Reader EMPTY = (_, _) -> 0;

    private static Reader constant(int value) {
        return (out, n) -> {
            out.asSlice(0, n).fill((byte) value);
            return n;
        };
    }

    private static RandomConfig settings() {
        return SiliconRandom.builder()
                .statistics(true)
                .maxRetries(0)
                .startupCheck(StartupCheck.NONE)
                .configuration();
    }

    private static SiliconRandom x86(RandomConfig config, Reader primary, Reader alternate) {
        return TestSources.select(
                config,
                Engine.QUIET,
                s ->
                        switch (s) {
                            case RDSEED -> primary;
                            case RDRAND -> alternate;
                            default -> throw new UnsupportedInstructionException(s, "unavailable");
                        });
    }

    @ParameterizedTest
    @CsvSource({"RDSEED,RDRAND", "RNDRRS,RNDR"})
    void partialPrefixFallbackAndRecoveryInOneRequest(Source preferred, Source fallback) {
        var events = new ArrayList<List<Source>>();
        var listener =
                new RandomListener() {
                    @Override
                    public void onFallback(@NonNull Source from, @NonNull Source to) {
                        events.add(List.of(from, to));
                    }

                    @Override
                    public void onRecovery(@NonNull Source from, @NonNull Source to) {
                        events.add(List.of(from, to));
                    }
                };
        var calls = new AtomicInteger();
        var rng =
                TestSources.select(
                        settings(),
                        listener,
                        s -> {
                            if (s == preferred)
                                return (out, n) ->
                                        constant(1).read(out, calls.getAndIncrement() == 0 ? 8 : n);
                            if (s == fallback) return constant(2);
                            throw new UnsupportedInstructionException(s, "unavailable");
                        });
        assertTrue(rng.sourcesUsed().isEmpty());
        assertTrue(rng.nextBytesWithSources(new byte[0]).isEmpty());
        byte[] data = new byte[41];
        assertEquals(Set.of(preferred, fallback), rng.nextBytesWithSources(data));
        for (int i = 0; i < data.length; i++) assertEquals(i >= 8 && i < 16 ? 2 : 1, data[i]);
        assertEquals(List.of(List.of(preferred, fallback), List.of(fallback, preferred)), events);
        assertEquals(preferred, rng.preferredSource());
        assertEquals(preferred, rng.activeSource());
        assertEquals(preferred, rng.selectionReport().selectedSource());
        assertEquals(Set.of(preferred, fallback), rng.sourcesUsed());
        var stats = rng.statistics();
        assertEquals(1, stats.fallbackEvents());
        assertEquals(1, stats.recoveryEvents());
        assertEquals(1, stats.generationRequests());
        assertEquals(7, stats.hardwareAttempts());
        assertEquals(0, stats.hardwareRetries());
        var bytesBySource = stats.bytesBySource();
        assertEquals(Map.of(preferred, 33L, fallback, 8L), bytesBySource);
        assertThrows(UnsupportedOperationException.class, bytesBySource::clear);
    }

    @Test
    void startupStallKeepsPreferredReaderForRecovery() {
        var attempts = new AtomicInteger();
        var rng =
                x86(
                        settings().toBuilder().startupCheck(StartupCheck.BASIC).configuration(),
                        (out, n) -> attempts.getAndIncrement() == 0 ? 0 : constant(1).read(out, n),
                        constant(2));
        assertTrue(rng.usedFallback());
        assertEquals(Source.RDRAND, rng.source());
        assertEquals(Source.RDRAND, rng.activeSource());
        assertEquals(Source.RDSEED, rng.preferredSource());
        assertTrue(rng.sourcesUsed().isEmpty());
        assertEquals(0, rng.statistics().bytesGenerated());
        assertEquals(Set.of(Source.RDSEED), rng.nextBytesWithSources(new byte[8]));
        assertEquals(Source.RDSEED, rng.activeSource());
        assertEquals(1, rng.statistics().recoveryEvents());
        assertEquals(Source.RDRAND, rng.selectionReport().selectedSource());
    }

    @Test
    void backoffGrowsIsCappedAndExpiresBetweenCalls() {
        var now = new AtomicLong(0);
        var probes = new AtomicInteger();
        var capacity = new AtomicBoolean();
        var pair =
                new HardwarePair(
                        Source.RDSEED,
                        (_, n) -> {
                            probes.incrementAndGet();
                            return capacity.get() ? n : 0;
                        },
                        Source.RDRAND,
                        constant(7),
                        Source.RDSEED,
                        now::get);
        var out = java.lang.foreign.MemorySegment.ofArray(new byte[8192]);
        for (int expected : new int[] {8, 16, 32, 64, 128, 256, 512, 1024, 2048, 4096, 4096}) {
            assertEquals(expected, pair.read(out, 8192, new HardwarePair.Batch()).fallbackBytes);
        }
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        assertEquals(12, probes.get());
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        assertEquals(12, probes.get());
        now.set(1_000_000);
        capacity.set(true);
        assertTrue(pair.read(out, 8, new HardwarePair.Batch()).recovered);
        assertEquals(13, probes.get());
        assertEquals(Source.RDSEED, pair.active());
        capacity.set(false);
        assertEquals(8, pair.read(out, 8192, new HardwarePair.Batch()).fallbackBytes);
    }

    @Test
    void alternateStallDuringBackoffImmediatelyRechecksPreferredSource() {
        var ready = new AtomicBoolean();
        Reader primary = (out, n) -> ready.get() ? constant(1).read(out, n) : 0;
        Reader fallback = (out, n) -> ready.get() ? 0 : constant(2).read(out, n);
        var pair =
                new HardwarePair(
                        Source.RDSEED, primary, Source.RDRAND, fallback, Source.RDSEED, () -> 0L);
        var engine = new Engine(Source.RDSEED, primary, settings(), Engine.QUIET, pair);
        engine.word(true);
        engine.word(true);
        // Eight bytes remain in the second window. No delayed retries are allowed.
        ready.set(true);
        assertEquals(0x0101010101010101L, engine.word(true));
        assertEquals(0, engine.statistics().hardwareRetries());
        assertEquals(6, engine.statistics().hardwareAttempts());
        assertEquals(1, engine.statistics().recoveryEvents());
    }

    @Test
    void preferredSourceHealthProbeDoesNotCountOrChangeFallbackState() {
        var rng = x86(settings(), EMPTY, constant(0));
        assertEquals(0, rng.nextLong());
        assertEquals(Source.RDRAND, rng.activeSource());
        var stats = rng.statistics();
        assertEquals(HealthStatus.FAILED, rng.probe().status());
        assertEquals(stats, rng.statistics());
        assertEquals(Set.of(Source.RDRAND), rng.sourcesUsed());
        assertEquals(Source.RDRAND, rng.activeSource());
    }

    @Test
    void pairedFallbackRequiresPermissionAndAnAvailablePartner() {
        assertTrue(RandomConfig.defaults().dynamicFallback());
        assertTrue(RandomConfig.hardwareOnly().dynamicFallback());
        assertFalse(RandomConfig.freshEntropyOnly().dynamicFallback());
        assertFalse(RandomConfig.fast().dynamicFallback());
        var explicit = settings().toBuilder().sources(Source.RDSEED, Source.RDRAND).configuration();
        assertFalse(explicit.dynamicFallback());
        for (var config :
                List.of(
                        explicit,
                        settings().toBuilder()
                                .dynamicFallback(false)
                                .hardwareOnly()
                                .configuration(),
                        settings().toBuilder()
                                .hardwareOnly()
                                .dynamicFallback(false)
                                .configuration(),
                        settings().toBuilder().freshEntropyOnly().configuration(),
                        settings().toBuilder()
                                .sources(Source.RDSEED)
                                .dynamicFallback(true)
                                .configuration())) {
            var rng = x86(config, EMPTY, constant(2));
            assertThrows(RetryLimitExceededException.class, rng::nextLong);
            assertTrue(rng.sourcesUsed().isEmpty());
        }
        var custom = explicit.toBuilder().dynamicFallback(true).statistics(false).configuration();
        var enabled = x86(custom, EMPTY, constant(2));
        assertEquals(Set.of(Source.RDRAND), enabled.nextBytesWithSources(new byte[3]));
        assertEquals(Set.of(Source.RDRAND), enabled.sourcesUsed());
        assertTrue(enabled.statistics().bytesBySource().isEmpty());
        assertEquals(0, enabled.statistics().fallbackEvents());
        assertFalse(enabled.usedFallback());
        var missing =
                TestSources.select(
                        settings(),
                        Engine.QUIET,
                        s -> {
                            if (s == Source.RDSEED) return EMPTY;
                            throw new UnsupportedInstructionException(s, "unavailable");
                        });
        assertThrows(RetryLimitExceededException.class, missing::nextLong);
    }

    @Test
    void hardwareFaultsAndBadCountsAreNeverTemporaryStalls() {
        var calls = new AtomicInteger();
        Reader alternate =
                (_, n) -> {
                    calls.incrementAndGet();
                    return n;
                };
        Reader broken =
                (_, _) -> {
                    throw new IllegalStateException("fault");
                };
        var startupConfig = settings().toBuilder().startupCheck(StartupCheck.BASIC).configuration();
        for (var invalid :
                List.of(broken, (_, _) -> -1, (_, _) -> 3, (_, n) -> n + 1)) {
            var rng = x86(settings(), invalid, alternate);
            var fault = assertThrows(HardwareFailureException.class, rng::nextLong);
            assertEquals(Source.RDSEED, fault.source());
            assertEquals(0, rng.statistics().fallbackEvents());
            assertEquals(FailureStage.GENERATION, fault.failureStage());
            var startup = assertThrows(HardwareFailureException.class, () -> x86(startupConfig, invalid, alternate));
            assertEquals(FailureStage.STARTUP_PROBE, startup.failureStage());
        }
        assertEquals(0, calls.get());
        var failed = x86(settings(), EMPTY, broken);
        assertEquals(
                Source.RDRAND,
                assertThrows(HardwareFailureException.class, failed::nextLong).source());
        assertEquals(1, failed.statistics().failedRequests());
    }

    @Test
    void simultaneousStallsHonorRetryLimitAndAttributeFailures() {
        var retried = new ArrayList<Source>();
        var failures = new ArrayList<Source>();
        var config = settings().toBuilder().maxRetries(2).configuration();
        var listener =
                new RandomListener() {
                    @Override
                    public void onRetry(@NonNull Source source, int attempt) {
                        retried.add(source);
                    }

                    @Override
                    public void onFailure(@NonNull Source source, @NonNull RandomGenerationException ex) {
                        failures.add(source);
                    }
                };
        var rng = TestSources.select(config, listener, _ -> EMPTY);
        assertThrows(RetryLimitExceededException.class, rng::nextLong);
        assertEquals(List.of(Source.RDRAND, Source.RDRAND), retried);
        assertEquals(List.of(Source.RDRAND), failures);
        assertEquals(6, rng.statistics().hardwareAttempts());
        assertEquals(0, rng.statistics().fallbackEvents());
        assertEquals(0, rng.statistics().bytesGenerated());
        assertTrue(rng.sourcesUsed().isEmpty());
    }

    @Test
    void directBufferUsesBothReadersWithoutOverwritingNeighbors() {
        var calls = new AtomicInteger();
        var rng =
                x86(
                        settings(),
                        (out, n) -> calls.getAndIncrement() == 0 ? 0 : constant(1).read(out, n),
                        constant(2));
        var buffer = ByteBuffer.allocateDirect(65549);
        buffer.position(2).limit(65546);
        rng.nextBytes(buffer);
        assertEquals(buffer.limit(), buffer.position());
        buffer.clear();
        for (int i = 0; i < buffer.capacity(); i++) {
            assertEquals(i < 2 || i >= 65546 ? 0 : i < 10 ? 2 : 1, buffer.get(i));
        }
        assertEquals(8, rng.statistics().bytesFrom(Source.RDRAND));
        assertEquals(65536, rng.statistics().bytesFrom(Source.RDSEED));
        assertEquals(0, rng.statistics().bytesFrom(Source.OS));
    }

    @Test
    void serialAlternationReportsEveryTransition() {
        var reads = new AtomicInteger();
        var rng =
                x86(
                        settings(),
                        (out, n) -> reads.getAndIncrement() % 2 == 0 ? 0 : constant(1).read(out, n),
                        constant(2));
        for (int i = 0; i < 400; i++) rng.nextLong();
        assertEquals(200, rng.statistics().fallbackEvents());
        assertEquals(200, rng.statistics().recoveryEvents());
    }

    @Test
    void concurrentCallersGetTheirOwnAttributionAndConsistentTotals() throws Exception {
        var draws = new AtomicInteger();
        var start = new CyclicBarrier(4);
        var readers = new CyclicBarrier(4);
        // Every group of four reads stalls or recovers together. The barrier inside
        // the reader also detects a regression to serializing native calls.
        var config =
                settings().toBuilder()
                        .recoveryPolicy(RecoveryPolicy.builder().maximumBytes(8).build())
                        .configuration();
        var rng =
                x86(
                        config,
                        (out, n) -> {
                            int wave = draws.getAndIncrement() / 4;
                            readers.await(10, TimeUnit.SECONDS);
                            return wave % 2 == 0 ? 0 : constant(1).read(out, n);
                        },
                        constant(2));
        try (var pool = Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) {
                jobs.add(
                        pool.submit(() -> {
                            var target = new byte[8];
                            for (int j = 0; j < 100; j++) {
                                start.await(10, TimeUnit.SECONDS);
                                var used = rng.nextBytesWithSources(target);
                                assertEquals(j % 2 == 0 ? 2 : 1, target[0]);
                                assertEquals(
                                        Set.of(target[0] == 1 ? Source.RDSEED : Source.RDRAND),
                                        used);
                            }
                            return null;
                        }));
            }
            for (var job : jobs) job.get(15, TimeUnit.SECONDS);
        }
        var stats = rng.statistics();
        assertEquals(400, stats.generationRequests());
        assertEquals(50, stats.fallbackEvents());
        assertEquals(50, stats.recoveryEvents());
        assertEquals(3200, stats.bytesGenerated());
        assertEquals(Map.of(Source.RDSEED, 1600L, Source.RDRAND, 1600L), stats.bytesBySource());
        assertEquals(Source.RDSEED, rng.activeSource());
    }
}
