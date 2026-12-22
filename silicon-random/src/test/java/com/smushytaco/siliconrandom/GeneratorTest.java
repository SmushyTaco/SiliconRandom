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

package com.smushytaco.siliconrandom;

import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.*;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.report.HealthStatus;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class GeneratorTest {
    static Stream<Source> available() {
        return SiliconRandom.availableSources().stream();
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void nullnessIsPublished() {
        assertTrue(
                SiliconRandom.class
                        .getPackage()
                        .isAnnotationPresent(org.jspecify.annotations.NullMarked.class));
        assertThrows(NullPointerException.class, () -> SiliconRandom.require(null));
        var rng = SiliconRandom.jdk();
        assertThrows(NullPointerException.class, () -> rng.nextBytes((byte[]) null));
    }

    @Test
    void discoveryAndRealOs() {
        Capabilities c = Hardware.capabilities();
        String expectedPlatform = System.getProperty("siliconrandom.test.platform");
        if (expectedPlatform != null) {
            assertEquals(expectedPlatform, c.operatingSystem() + "/" + c.architecture());
        }
        assertTrue(c.nativeAccessEnabled());
        assertTrue(c.nativeLibraryLoaded(), c.sources().toString());
        assertTrue(Source.OS.isAvailable(), Source.OS.info().toString());
        assertSame(Source.OS, SiliconRandom.os().source());
        var sources = c.sources();
        assertEquals(6, sources.size());
        assertThrows(UnsupportedOperationException.class, sources::clear);
        assertTrue(SiliconRandom.auto().source().isAvailable());
        assertFalse(Hardware.supports(Source.OS));
        assertEquals(
                RandomConfig.hardwareOnly().sources().stream().filter(c::available).findFirst(),
                c.preferredHardwareSource());
        for (Source s : Source.values()) {
            assertEquals(c.available(s), c.supports(s));
            if (!s.isAvailable()) {
                assertThrows(SourceUnavailableException.class, () -> SiliconRandom.require(s));
                assertTrue(SiliconRandom.tryCreate(s).isEmpty());
                var other = SiliconRandom.prefer(s, Source.OS);
                assertTrue(other.usedFallback());
                assertEquals(2, other.selectionReport().attempts().size());
                assertEquals(Source.OS, other.source());
            }
        }
    }

    @Test
    void hardwareSingleReadsRespectCpuArchitecture() {
        Capabilities c = Hardware.capabilities();
        if (c.rdrand()) {
            Hardware.rdrand();
            Hardware.tryRdrand();
        } else assertThrows(SourceUnavailableException.class, Hardware::tryRdrand);
        if (c.rdseed()) {
            Hardware.rdseed();
            Hardware.tryRdseed();
        } else assertThrows(SourceUnavailableException.class, Hardware::tryRdseed);
        if (c.rndr()) {
            Hardware.rndr();
            Hardware.tryRndr();
        } else assertThrows(SourceUnavailableException.class, Hardware::tryRndr);
        if (c.rndrrs()) {
            Hardware.rndrrs();
            Hardware.tryRndrrs();
        } else assertThrows(SourceUnavailableException.class, Hardware::tryRndrrs);
        if (!c.hardwareSources().isEmpty()) assertTrue(SiliconRandom.hardware().isHardwareBacked());
    }

    @ParameterizedTest
    @MethodSource("available")
    void generatorsAndRanges(Source s) {
        var rng = SiliconRandom.require(s);
        assertFalse(rng.usedFallback());
        assertEquals(s, rng.source());
        assertEquals(s.info(), rng.sourceInfo());
        assertEquals(s.type(), rng.sourceType());
        assertFalse(rng.statistics().enabled());
        assertEquals(0, rng.bytes(0).length);
        assertThrows(IllegalArgumentException.class, () -> rng.bytes(-1));
        assertEquals(13, rng.bytes(13).length);
        assertTrue(rng.ints(20, -5, 1).allMatch(i -> i >= -5 && i <= 0));
        assertTrue(rng.nextUnsignedByte() < 256);
        assertTrue(rng.nextUnsignedShort() < 65536);
        assertTrue(rng.nextUnsignedInt() >= 0);
        assertEquals(4, rng.nextUUID().version());
        assertEquals(2, rng.nextUUID().variant());
        assertEquals(BigInteger.ZERO, rng.nextBigInteger(0));
        assertEquals(BigInteger.ZERO, rng.nextBigInteger(BigInteger.ONE));
        assertThrows(IllegalArgumentException.class, () -> rng.nextBigInteger(-1));
        assertThrows(IllegalArgumentException.class, () -> rng.nextBigInteger(BigInteger.ZERO));
        var min = BigInteger.TEN.negate();
        var bound = BigInteger.ONE.shiftLeft(129).add(BigInteger.ONE);
        var sample = rng.nextBigInteger(min, bound);
        assertTrue(sample.compareTo(min) >= 0 && sample.compareTo(bound) < 0);
    }

    @ParameterizedTest
    @MethodSource("available")
    void buffersAndSegments(Source s) {
        var rng = SiliconRandom.require(s);
        for (ByteBuffer buf : List.of(ByteBuffer.allocateDirect(88), ByteBuffer.allocate(88))) {
            buf.put(0, (byte) 5).put(87, (byte) 7).position(1).limit(87);
            rng.nextBytes(buf);
            assertEquals(87, buf.position());
            buf.clear();
            assertEquals(5, buf.get(0));
            assertEquals(7, buf.get(87));
            var readOnlyBuffer = buf.asReadOnlyBuffer();
            assertThrows(ReadOnlyBufferException.class, () -> rng.nextBytes(readOnlyBuffer));
        }
        var array = new byte[10];
        rng.nextBytes(array, 1, 8);
        assertEquals(0, array[0] | array[9]);
        assertThrows(IndexOutOfBoundsException.class, () -> rng.nextBytes(array, 4, 7));
        MemorySegment segment;
        try (var arena = Arena.ofConfined()) {
            segment = arena.allocate(64);
            rng.nextBytes(segment, 2, 49);
            var readOnlySegment = segment.asReadOnly();
            assertThrows(IllegalArgumentException.class, () -> rng.nextBytes(readOnlySegment));
        }
        assertThrows(IllegalStateException.class, () -> rng.nextBytes(segment));
    }

    @Test
    void parallelBulkReadsAndCounters() throws Exception {
        var rng = SiliconRandom.builder().sources(Source.OS).statistics(true).build();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<Future<byte[]>>();
            for (int i = 0; i < 32; i++) tasks.add(pool.submit(() -> rng.bytes(131073)));
            Set<String> outputs = new HashSet<>();
            for (var task : tasks)
                assertTrue(outputs.add(HexFormat.of().formatHex(task.get(), 0, 32)));
        }
        assertEquals(32, rng.statistics().generationRequests());
        assertEquals(32L * 131073, rng.statistics().bytesGenerated());
        assertTrue(rng.statistics().bytesPerSecond() > 0);
        assertEquals(0, rng.statistics().hardwareAttempts());
    }

    @Test
    void sourcePoliciesAgreeAcrossFactoriesAndBuilders() {
        var defaults = RandomConfig.defaults();
        var hardware = RandomConfig.hardwareOnly();
        var fast = RandomConfig.fast();
        assertEquals(
                List.of(
                        Source.RDSEED,
                        Source.RNDRRS,
                        Source.RDRAND,
                        Source.RNDR,
                        Source.OS,
                        Source.JDK),
                defaults.sources());
        assertEquals(
                List.of(Source.RDSEED, Source.RNDRRS, Source.RDRAND, Source.RNDR),
                hardware.sources());
        assertEquals(List.of(Source.RDRAND, Source.RNDR, Source.OS, Source.JDK), fast.sources());
        assertEquals(defaults, SiliconRandom.auto().configuration());
        assertEquals(fast, SiliconRandom.fast().configuration());
        assertEquals(hardware, SiliconRandom.builder().hardwareOnly().configuration());
        assertEquals(
                RandomConfig.freshEntropyOnly(),
                SiliconRandom.builder().freshEntropyOnly().configuration());
        var custom = SiliconRandom.builder().maxRetries(3).statistics(true).fast().configuration();
        assertEquals(fast.toBuilder().maxRetries(3).statistics(true).configuration(), custom);
    }

    @Test
    void selectionPrefersFreshEntropyAndFastSkipsItOnBothArchitectures() {
        for (var pair :
                List.of(
                        List.of(Source.RDSEED, Source.RDRAND),
                        List.of(Source.RNDRRS, Source.RNDR))) {
            var fresh = pair.getFirst();
            var bulk = pair.getLast();
            assertEquals(fresh, selectFrom(RandomConfig.defaults(), pair));
            assertEquals(fresh, selectFrom(RandomConfig.hardwareOnly(), pair));
            assertEquals(bulk, selectFrom(RandomConfig.fast(), pair));
            var bulkOnly = List.of(bulk);
            var freshOnly = RandomConfig.freshEntropyOnly();
            assertEquals(bulk, selectFrom(RandomConfig.defaults(), bulkOnly));
            assertThrows(NoAvailableSourceException.class, () -> selectFrom(freshOnly, bulkOnly));
            assertEquals(
                    Source.OS,
                    selectFrom(RandomConfig.fast(), List.of(fresh, Source.OS, Source.JDK)));
        }
    }

    // Simulate successful and stalled startup probes independently of the test host's CPU.
    private static Source selectFrom(RandomConfig policy, List<Source> ready) {
        var config = policy.toBuilder().maxRetries(0).configuration();
        return TestSources.select(
                        config,
                        Engine.QUIET,
                        source -> (_, length) -> ready.contains(source) ? length : 0)
                .source();
    }

    @Test
    void configIsDefensive() {
        var sources = new ArrayList<>(List.of(Source.OS));
        var config = SiliconRandom.builder().sources(sources).configuration();
        sources.clear();
        var configuredSources = config.sources();
        assertEquals(List.of(Source.OS), configuredSources);
        assertEquals(config, config.toBuilder().configuration());
        assertThrows(UnsupportedOperationException.class, configuredSources::clear);
        var noSources = SiliconRandom.builder().sources(List.of());
        assertThrows(IllegalArgumentException.class, noSources::build);
        assertThrows(
                IllegalArgumentException.class, () -> SiliconRandom.prefer(Source.OS, Source.OS));
        var negativeRetries = SiliconRandom.builder().maxRetries(-1);
        assertThrows(IllegalArgumentException.class, negativeRetries::build);
        var zeroTimeout = SiliconRandom.builder().retryTimeout(Duration.ZERO);
        assertThrows(IllegalArgumentException.class, zeroTimeout::build);
        assertEquals(
                List.of(Source.RDSEED, Source.RNDRRS), RandomConfig.freshEntropyOnly().sources());
    }

    @ParameterizedTest
    @EnumSource(RetryStrategy.class)
    void retriesKeepSuccessfulWordsAndAcceptZero(RetryStrategy strategy) {
        var cfg =
                SiliconRandom.builder()
                        .sources(Source.RDSEED)
                        .retryStrategy(strategy)
                        .statistics(true)
                        .maxRetries(2)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var steps = new AtomicInteger();
        var observed = new AtomicInteger();
        var rng =
                TestSources.select(
                        cfg,
                        new RandomListener() {
                            @Override
                            public void onRetry(@NonNull Source s, int i) {
                                observed.set(i);
                            }
                        },
                        _ ->
                                (mem, n) -> {
                                    int step = steps.getAndIncrement();
                                    if (step == 0) {
                                        mem.asSlice(0, 8).fill((byte) 1);
                                        return 8;
                                    }
                                    mem.asSlice(0, n).fill((byte) 0);
                                    return n;
                                });
        assertArrayEquals(new byte[] {1, 1, 1, 1, 1, 1, 1, 1, 0, 0}, rng.bytes(10));
        assertEquals(0, rng.nextLong());
        assertEquals(1, observed.get());
        assertEquals(4, rng.statistics().hardwareAttempts());
        assertEquals(0.25, rng.statistics().retryRate());
    }

    @Test
    void progressStartsANewRetryBudget() {
        var cfg =
                SiliconRandom.builder()
                        .sources(Source.RDSEED)
                        .statistics(true)
                        .maxRetries(1)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var rng =
                TestSources.select(
                        cfg,
                        Engine.QUIET,
                        _ ->
                                (mem, n) -> {
                                    int done = Math.min(n, 8);
                                    mem.asSlice(0, done).fill((byte) 42);
                                    return done;
                                });
        var data = rng.bytes(41);
        for (byte value : data) assertEquals(42, value);
        assertEquals(5, rng.statistics().hardwareRetries());
    }

    @Test
    void selectionAndFailureCannotChangeAPinnedGenerator() {
        var cfg =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.OS)
                        .statistics(true)
                        .maxRetries(1)
                        .configuration();
        var loads = new AtomicInteger();
        var rng =
                TestSources.select(
                        cfg,
                        Engine.QUIET,
                        _ -> {
                            loads.incrementAndGet();
                            AtomicInteger calls = new AtomicInteger();
                            return (_, n) -> calls.getAndIncrement() == 0 ? n : 0;
                        });
        assertThrows(RetryLimitExceededException.class, rng::nextLong);
        assertEquals(1, loads.get());
        assertEquals(1, rng.statistics().failureRate());
        assertEquals(HealthStatus.FAILED, rng.probe().status());
        var fallback =
                TestSources.select(
                        cfg, Engine.QUIET, source -> (_, n) -> source == Source.OS ? n : 0);
        assertEquals(Source.OS, fallback.source());
        assertEquals(
                Availability.STARTUP_PROBE_FAILED,
                fallback.selectionReport().attempts().getFirst().availability());
        var failure =
                assertThrows(
                        NoAvailableSourceException.class,
                        () -> TestSources.select(cfg, Engine.QUIET, _ -> (_, _) -> 0));
        assertEquals(2, failure.getSuppressed().length);
        assertEquals(FailureReason.RETRY_LIMIT_EXCEEDED,
                fallback.selectionReport().attempts().getFirst().failureReason().orElseThrow());
    }

    @Test
    void errorsAndTimeoutAreDistinct() {
        var cfg =
                SiliconRandom.builder()
                        .sources(Source.RDRAND)
                        .retryTimeout(Duration.ofNanos(1))
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var timeout = TestSources.select(cfg, Engine.QUIET, _ -> (_, _) -> 0);
        assertThrows(GenerationTimeoutException.class, timeout::nextLong);
        var corrupt = TestSources.select(cfg, Engine.QUIET, _ -> (_, _) -> 3);
        assertThrows(HardwareFailureException.class, corrupt::nextLong);
    }
}
