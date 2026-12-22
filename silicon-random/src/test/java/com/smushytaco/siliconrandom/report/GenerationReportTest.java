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

package com.smushytaco.siliconrandom.report;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.RetryLimitExceededException;
import com.smushytaco.siliconrandom.exception.StartupCheckException;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.FailureReason;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GenerationReportTest {
    @Test
    void contributorMapsHandleEveryCombinationAndStayIndependent() {
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .statistics(true)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var primaryCalls = new AtomicInteger();
        var rng =
                TestSources.select(
                        config,
                        Engine.QUIET,
                        source ->
                                (out, n) -> {
                                    if (source == Source.RDSEED && primaryCalls.incrementAndGet() == 1)
                                        return 0;
                                    out.asSlice(0, n).fill((byte) 1);
                                    return n;
                                });
        var empty = rng.statistics();
        var alternate = rng.generate(new byte[8]);
        var first = rng.statistics();
        var primary = rng.generate(new byte[16]);
        var mixed = rng.statistics();
        assertEquals(Map.of(), empty.bytesBySource());
        assertEquals(Map.of(Source.RDRAND, 8L), alternate.bytesBySource());
        var firstTotals = first.bytesBySource();
        var mixedTotals = mixed.bytesBySource();
        assertEquals(alternate.bytesBySource(), firstTotals);
        assertEquals(Map.of(Source.RDSEED, 16L), primary.bytesBySource());
        assertEquals(Map.of(Source.RDSEED, 16L, Source.RDRAND, 8L), mixedTotals);
        assertEquals(0, primary.bytesFrom(Source.RDRAND));
        assertEquals(0, first.bytesFrom(Source.RDSEED));
        assertThrows(UnsupportedOperationException.class, firstTotals::clear);
        assertThrows(UnsupportedOperationException.class, mixedTotals::clear);
    }

    @Test
    void publicConstructorsStillCopyCallerOwnedMaps() {
        var totals = new java.util.EnumMap<Source, Long>(Source.class);
        totals.put(Source.OS, 32L);
        var report = new GenerationReport(32, totals, 0, 0, 0, 0, Duration.ZERO);
        var stats = new RandomStatistics(true, 32, 1, 0, 0, 0, Duration.ZERO, 0, 0, totals);
        totals.clear();
        var reportTotals = report.bytesBySource();
        var statsTotals = stats.bytesBySource();
        assertEquals(Map.of(Source.OS, 32L), reportTotals);
        assertEquals(reportTotals, statsTotals);
        assertThrows(UnsupportedOperationException.class, reportTotals::clear);
        assertThrows(UnsupportedOperationException.class, statsTotals::clear);
    }

    @Test
    void oneFillTracksTransitionsRetriesAndBytesWithGlobalStatisticsOff() {
        var first = new AtomicInteger();
        var second = new AtomicInteger();
        var rng =
                TestSources.select(
                        SiliconRandom.builder().startupCheck(StartupCheck.NONE).configuration(),
                        Engine.QUIET,
                        s ->
                                (out, n) -> {
                                    if (s == Source.RDSEED && first.getAndIncrement() < 2) return 0;
                                    if (s == Source.RDRAND && second.getAndIncrement() == 0)
                                        return 0;
                                    out.asSlice(0, n).fill((byte) 3);
                                    return n;
                                });
        var report = rng.generate(new byte[33]);
        assertEquals(33, report.bytesGenerated());
        assertEquals(1, report.hardwareRetries());
        assertEquals(1, report.fallbackEvents());
        assertEquals(1, report.recoveryEvents());
        assertEquals(8, report.hardwareAttempts());
        var totals = report.bytesBySource();
        assertEquals(Map.of(Source.RDSEED, 17L, Source.RDRAND, 16L), totals);
        assertFalse(report.generationTime().isNegative());
        assertThrows(UnsupportedOperationException.class, totals::clear);
        assertEquals(0, rng.statistics().generationRequests());
        assertEquals(Map.of(Source.RDSEED, 8L), rng.generate(new byte[8]).bytesBySource());
    }

    @Test
    void reportsHandleSegmentsSlicesAndEmptyRequests() {
        var rng = SiliconRandom.builder().sources(Source.JDK).statistics(true).build();
        byte[] bytes = new byte[65540];
        assertEquals(65538, rng.generate(bytes, 1, 65538).bytesFrom(Source.JDK));
        assertEquals(0, bytes[0] | bytes[65539]);
        var direct = ByteBuffer.allocateDirect(51).position(1).limit(50);
        assertEquals(49, rng.generate(direct).bytesGenerated());
        assertEquals(50, direct.position());
        assertEquals(
                17,
                rng.generate(MemorySegment.ofArray(bytes).asSlice(10, 17)).bytesFrom(Source.JDK));
        assertTrue(rng.generate(new byte[0]).bytesBySource().isEmpty());
        assertEquals(0, rng.generate(new byte[0]).hardwareAttempts());
        assertEquals(65538 + 49 + 17, rng.statistics().bytesGenerated());
        var readOnly = direct.asReadOnlyBuffer();
        assertThrows(java.nio.ReadOnlyBufferException.class, () -> rng.generate(readOnly));
        assertThrows(IndexOutOfBoundsException.class, () -> rng.generate(bytes, -1, 8));
    }

    @Test
    void customRecoveryWindowsAreAppliedAndValidated() {
        var policy =
                RecoveryPolicy.builder()
                        .initialBytes(24)
                        .maximumBytes(40)
                        .maximumDelay(Duration.ofMillis(2))
                        .build();
        var config =
                SiliconRandom.builder()
                        .recoveryPolicy(policy)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        assertEquals(config, config.toBuilder().configuration());
        var sizes = new java.util.ArrayList<Integer>();
        var rng =
                TestSources.select(
                        config,
                        Engine.QUIET,
                        s ->
                                (_, n) -> {
                                    if (s == Source.RDSEED) return 0;
                                    sizes.add(n);
                                    return n;
                                });
        assertEquals(120, rng.generate(new byte[120]).bytesFrom(Source.RDRAND));
        assertEquals(java.util.List.of(24, 40, 40, 16), sizes);
        var validDelay = Duration.ofSeconds(1);
        assertThrows(IllegalArgumentException.class, () -> new RecoveryPolicy(0, 8, validDelay));
        assertThrows(IllegalArgumentException.class, () -> new RecoveryPolicy(8, 9, validDelay));
        assertThrows(IllegalArgumentException.class, () -> new RecoveryPolicy(16, 8, validDelay));
        assertThrows(
                IllegalArgumentException.class, () -> new RecoveryPolicy(8, 16, Duration.ZERO));
    }

    @Test
    void extendedStartupDetectsStuckWordsButAllowsSingleZerosAndBasicChecks() {
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED)
                        .startupCheck(StartupCheck.EXTENDED)
                        .maxRetries(0)
                        .statistics(true)
                        .configuration();
        Reader stuck =
                (out, n) -> {
                    out.asSlice(0, n).fill((byte) 0);
                    return n;
                };
        assertThrows(
                StartupCheckException.class,
                () -> TestSources.select(config, Engine.QUIET, _ -> stuck));
        assertThrows(
                RetryLimitExceededException.class,
                () -> TestSources.select(config, Engine.QUIET, _ -> (_, _) -> 0));
        var calls = new AtomicInteger();
        Reader increasing =
                (out, n) -> {
                    out.asSlice(0, n).fill((byte) calls.getAndIncrement());
                    return n;
                };
        var rng = TestSources.select(config, Engine.QUIET, _ -> increasing);
        assertEquals(16, calls.get());
        assertEquals(0, rng.statistics().generationRequests());
        assertTrue(rng.sourcesUsed().isEmpty());
        var basic = config.toBuilder().startupCheck(StartupCheck.BASIC).configuration();
        assertEquals(StartupCheck.BASIC, basic.startupCheck());
        assertEquals(0, TestSources.select(basic, Engine.QUIET, _ -> stuck).nextLong());
        var checked =
                config.toBuilder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .configuration();
        var backup =
                TestSources.select(
                        checked, Engine.QUIET, s -> s == Source.RDSEED ? stuck : increasing);
        assertEquals(Source.RDRAND, backup.preferredSource());
        assertTrue(backup.usedFallback());
        assertEquals(
                Availability.STARTUP_PROBE_FAILED,
                backup.selectionReport().attempts().getFirst().availability());
        assertEquals(FailureReason.STARTUP_CHECK_FAILED,
                backup.selectionReport().attempts().getFirst().failureReason().orElseThrow());
        calls.set(0);
        var primary =
                TestSources.select(
                        checked,
                        Engine.QUIET,
                        s ->
                                s == Source.RDRAND
                                        ? stuck
                                        : (out, n) ->
                                                calls.get() >= 16 ? 0 : increasing.read(out, n));
        assertThrows(RetryLimitExceededException.class, primary::nextLong);
    }
}
