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
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.GenerationTimeoutException;
import com.smushytaco.siliconrandom.exception.HardwareFailureException;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.exception.RetryLimitExceededException;
import com.smushytaco.siliconrandom.internal.ffm.PortableFallbackTest;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.SourceInfo;
import com.smushytaco.siliconrandom.report.HealthStatus;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class BackendRegressionTest {
    private static final class RecordingRandom extends SecureRandom {
        byte[] last;
        int calls;
        int largest;
        int total;
        byte[] first;
        int failAt;
        boolean fail;

        @Override
        public void nextBytes(byte[] bytes) {
            last = bytes;
            largest = Math.max(largest, bytes.length);
            total += bytes.length;
            if (++calls == 1) first = bytes;
            Arrays.fill(bytes, (byte) 0x3b);
            if (fail || calls == failAt) throw new IllegalStateException("Injected failure");
        }
    }

    private static SiliconRandom jdk(SecureRandom random) {
        var config =
                SiliconRandom.builder()
                        .sources(Source.JDK)
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .configuration();
        return TestSources.select(config, Engine.QUIET, _ -> new JdkReader(random));
    }

    @Test
    void jdkStateIsPerGeneratorAndHardwareBindingIsReusable() {
        var c = SiliconRandom.capabilities();
        assertNotSame(Discovery.current().reader(Source.JDK), Discovery.current().reader(Source.JDK));
        for (var cpu : c.hardwareSources()) assertSame(Discovery.current().reader(cpu), Discovery.current().reader(cpu));
    }

    @ParameterizedTest
    @ValueSource(ints = {65535, 65536, 65537, 1048576})
    void wholeArraysReachTheDrbgWithoutChunkCopies(int size) {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        var bytes = new byte[size];
        var report = rng.generate(bytes);
        assertSame(bytes, provider.last);
        assertEquals(1, provider.calls);
        assertEquals(size, report.bytesFrom(Source.JDK));
        assertEquals(size, rng.statistics().bytesGenerated());
        assertEquals(0x3b, bytes[0]);
        assertEquals(0x3b, bytes[size - 1]);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sliceCopiesUseBoundedWipedStorageAndRespectGuards(boolean direct) {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        int size = 65537;
        var buffer = direct ? ByteBuffer.allocateDirect(size + 2) : ByteBuffer.allocate(size + 2);
        buffer.position(1).limit(size + 1);
        var report = rng.generate(buffer);
        assertEquals(size, report.bytesGenerated());
        assertEquals(size + 1, buffer.position());
        buffer.clear();
        assertEquals(0, buffer.get(0));
        assertEquals(0, buffer.get(size + 1));
        for (int i = 1; i <= size; i++) assertEquals(0x3b, buffer.get(i));
        assertEquals(size, provider.total);
        assertTrue(provider.largest <= 8192);
        assertArrayEquals(new byte[provider.last.length], provider.last);
        provider.fail = true;
        buffer.position(1);
        assertThrows(RandomGenerationException.class, () -> rng.nextBytes(buffer));
        assertEquals(1, buffer.position());
        assertArrayEquals(new byte[provider.last.length], provider.last);
    }

    @Test
    void sliceTailFailureWipesBothBuffersAndLeavesPositionUnchanged() {
        var provider = new RecordingRandom();
        provider.failAt = 2;
        var rng = jdk(provider);
        var buffer = ByteBuffer.allocateDirect(8194).position(1);
        assertThrows(RandomGenerationException.class, () -> rng.nextBytes(buffer));
        assertEquals(1, buffer.position());
        assertEquals(8193, provider.total);
        assertArrayEquals(new byte[8192], provider.first);
        assertArrayEquals(new byte[1], provider.last);
        assertEquals(1, rng.statistics().failedRequests());
    }

    @Test
    void alternatingSliceSizesReuseWipedStorageOnPlatformThreads() {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        var bytes = new byte[8195];
        rng.generate(bytes, 1, 8191);
        byte[] small = provider.last;
        rng.generate(bytes, 1, 8192);
        byte[] block = provider.last;
        for (int i = 0; i < 5; i++) {
            rng.generate(bytes, 1, 8191);
            assertSame(small, provider.last);
            rng.generate(bytes, 1, 8192);
            assertSame(block, provider.last);
        }
        assertArrayEquals(new byte[8191], small);
        assertArrayEquals(new byte[8192], block);
    }

    @Test
    void jdkPlatformWordsNeedNoDirectMemory() throws Exception {
        PortableFallbackTest.run(HeapWordProbe.class, "-XX:MaxDirectMemorySize=1m");
    }

    /** Occupies the direct budget after provider startup, before a fresh worker's first word. */
    static final class HeapWordProbe {
        static void main() throws Exception {
            var rng = SiliconRandom.jdk();
            rng.nextLong();
            var pool = java.lang.management.ManagementFactory
                    .getPlatformMXBeans(java.lang.management.BufferPoolMXBean.class).stream()
                    .filter(bean -> bean.getName().equals("direct"))
                    .findFirst().orElseThrow();
            var task = new java.util.concurrent.FutureTask<>(rng::nextLong);
            var worker = Thread.ofPlatform().unstarted(task);
            var occupied = ByteBuffer.allocateDirect(Math.toIntExact((1L << 20) - pool.getTotalCapacity()));
            try {
                worker.start();
                task.get();
            } finally {
                java.lang.ref.Reference.reachabilityFence(occupied);
            }
        }
    }

    @Test
    void platformWordReusesWipedHeapStorageAfterNestedFailure() {
        var nested = new RecordingRandom();
        nested.fail = true;
        var inner = jdk(nested);
        var slot = new AtomicReference<byte[]>();
        var provider = new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                var previous = slot.getAndSet(bytes);
                if (previous != null) assertSame(previous, bytes);
                assertArrayEquals(new byte[Long.BYTES], bytes);
                for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) (i + 1);
                assertThrows(RandomGenerationException.class, inner::nextLong);
                assertNotSame(bytes, nested.last);
                assertArrayEquals(new byte[Long.BYTES], nested.last);
            }
        };
        var outer = jdk(provider);
        long expected = ByteBuffer.wrap(new byte[] {1, 2, 3, 4, 5, 6, 7, 8})
                .order(java.nio.ByteOrder.nativeOrder()).getLong();
        for (int i = 0; i < 2; i++) {
            assertEquals(expected, outer.nextLong());
            assertArrayEquals(new byte[Long.BYTES], slot.get());
        }
        assertEquals(16, outer.statistics().bytesGenerated());
        assertEquals(2, inner.statistics().failedRequests());
    }

    @Test
    void interleavedWordsDoNotEvictBlockOrTail() {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        var bytes = new byte[16385];
        rng.nextBytes(bytes, 1, 16383);
        byte[] block = provider.first;
        byte[] tail = provider.last;
        rng.nextLong();
        byte[] word = provider.last;
        for (int i = 0; i < 5; i++) {
            rng.nextBytes(bytes, 1, 8192);
            assertSame(block, provider.last);
            rng.nextLong();
            assertSame(word, provider.last);
            rng.nextBytes(bytes, 1, 8191);
            assertSame(tail, provider.last);
            rng.nextLong();
            assertSame(word, provider.last);
        }
        provider.fail = true;
        assertThrows(RandomGenerationException.class, rng::nextLong);
        assertSame(word, provider.last);
        assertArrayEquals(new byte[Long.BYTES], word);
        assertArrayEquals(new byte[8192], block);
        assertArrayEquals(new byte[8191], tail);
        provider.fail = false;
        rng.nextLong();
        assertSame(word, provider.last);
        assertArrayEquals(new byte[Long.BYTES], word);
    }

    @Test
    void nestedWordReadCannotBorrowTheOuterArray() {
        var nested = new RecordingRandom();
        var inner = jdk(nested);
        var outer = new AtomicReference<byte[]>();
        var provider =
                new SecureRandom() {
                    @Override
                    public void nextBytes(byte[] bytes) {
                        outer.set(bytes);
                        Arrays.fill(bytes, (byte) 1);
                        inner.nextLong();
                        assertNotSame(bytes, nested.last);
                        assertArrayEquals(new byte[Long.BYTES], nested.last);
                    }
                };
        var rng = jdk(provider);
        // Run twice to exercise an already populated slot.
        for (int i = 0; i < 2; i++) {
            assertEquals(0x0101010101010101L, rng.nextLong());
            assertArrayEquals(new byte[Long.BYTES], outer.get());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void jdkProbeUsesOneWipedWordEvenOnFailure(boolean virtual) throws Exception {
        if (virtual) {
            try (var workers = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                workers.submit(() -> checkProbeStorage(true)).get();
            }
        } else {
            checkProbeStorage(false);
        }
    }

    private static void checkProbeStorage(boolean virtual) {
        for (int failAt = 0; failAt <= 16; failAt++) {
            var provider = new RecordingRandom();
            var rng = jdk(provider);
            rng.nextLong();
            var scalar = provider.last;
            provider.calls = 0;
            provider.failAt = failAt;
            var before = rng.statistics();
            var health = rng.probe();
            int attempts = failAt == 0 ? 16 : failAt;
            assertEquals(attempts, provider.calls);
            assertEquals(failAt == 0 ? HealthStatus.HEALTHY : HealthStatus.FAILED, health.status());
            assertEquals(failAt == 0 ? 16 : failAt - 1, health.successfulReads());
            assertEquals(failAt == 0 ? 0 : 1, health.failedReads());
            assertEquals(before, rng.statistics());
            assertSame(provider.first, provider.last);
            var word = provider.last;
            assertArrayEquals(new byte[Long.BYTES], word);
            if (virtual) assertNotSame(scalar, word);
            else assertSame(scalar, word);

            provider.failAt = 0;
            rng.nextLong();
            if (virtual) assertNotSame(word, provider.last);
            else assertSame(word, provider.last);
        }
    }

    @Test
    void nestedJdkProbesAndScalarDrawsDoNotShareLiveStorage() {
        var nested = new RecordingRandom();
        var inner = jdk(nested);
        var slot = new AtomicReference<byte[]>();
        var provider = new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                var prior = slot.getAndSet(bytes);
                if (prior != null) assertSame(prior, bytes);
                Arrays.fill(bytes, (byte) 1);
                assertEquals(HealthStatus.HEALTHY, inner.probe().status());
                assertNotSame(bytes, nested.last);
                assertArrayEquals(new byte[8], nested.last);
                inner.nextLong();
                assertNotSame(bytes, nested.last);
                assertArrayEquals(new byte[8], nested.last);
                for (byte b : bytes) assertEquals(1, b);
            }
        };
        var outer = jdk(provider);
        assertEquals(0x0101010101010101L, outer.nextLong());
        assertEquals(HealthStatus.HEALTHY, outer.probe().status());
        assertArrayEquals(new byte[8], slot.get());
        assertEquals(8, outer.statistics().bytesGenerated());
        assertEquals(17 * 8, inner.statistics().bytesGenerated());
    }

    @Test
    void virtualThreadsDoNotCacheSliceStorage() throws Exception {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        var bytes = new byte[65];
        var thread = Thread.startVirtualThread(() -> {
            rng.generate(bytes, 1, 64);
            rng.generate(bytes, 1, 64);
        });
        thread.join();
        assertEquals(2, provider.calls);
        assertNotSame(provider.first, provider.last);
        assertArrayEquals(new byte[64], provider.first);
        assertArrayEquals(new byte[64], provider.last);
    }

    @Test
    void bytesWipesOnlyAbandonedArrays() {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        var successful = rng.bytes(64);
        assertSame(successful, provider.last);
        provider.fail = true;
        assertThrows(RandomGenerationException.class, () -> rng.bytes(64));
        assertArrayEquals(new byte[64], provider.last);
        for (byte b : successful) assertEquals(0x3b, b);
        assertEquals(1, rng.statistics().failedRequests());
        assertEquals(64, rng.statistics().bytesGenerated());
    }

    @Test
    void virtualJdkWordsUseIndependentWipedHeapArrays() throws Exception {
        var draws = new AtomicInteger();
        var seen = new AtomicReference<byte[]>();
        var provider =
                new SecureRandom() {
                    @Override
                    public void nextBytes(byte[] bytes) {
                        seen.set(bytes);
                        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) i;
                        if (draws.incrementAndGet() == 2) throw new IllegalStateException();
                    }
                };
        var config = SiliconRandom.builder().statistics(true).configuration();
        var engine = new Engine(Source.JDK, new JdkReader(provider), config, Engine.QUIET);
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            pool.submit(() -> {
                long expected =
                        ByteBuffer.wrap(new byte[] {0, 1, 2, 3, 4, 5, 6, 7})
                                .order(java.nio.ByteOrder.nativeOrder())
                                .getLong();
                assertEquals(expected, engine.word(true));
                var first = seen.get();
                assertArrayEquals(new byte[8], first);
                assertThrows(RandomGenerationException.class, () -> engine.word(true));
                assertNotSame(first, seen.get());
                assertArrayEquals(new byte[8], seen.get());
                assertEquals(8, engine.statistics().bytesGenerated());
                assertEquals(1, engine.statistics().failedRequests());
            }).get();
        }
    }

    @Test
    void smallHeapRequestsReuseStagingAndClearUnreportedWrites() {
        var scratch = new AtomicReference<MemorySegment>();
        var fail = new AtomicBoolean();
        Reader reader =
                (out, size) -> {
                    var first = scratch.compareAndExchange(null, out);
                    if (first != null) assertSame(first, out);
                    if (fail.get()) {
                        out.asSlice(0, (size + 1) / 2).fill((byte) 1);
                        throw new IllegalStateException("injected partial failure");
                    }
                    out.asSlice(0, size).fill((byte) 2);
                    return size;
                };
        var config =
                SiliconRandom.builder()
                        .sources(Source.OS)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var rng = TestSources.select(config, Engine.QUIET, _ -> reader);
        for (int n : new int[] {1, 31, 256, 8191, 8192, 17}) {
            var bytes = new byte[n + 2];
            var expected = new byte[n + 2];
            Arrays.fill(expected, 1, n + 1, (byte) 2);
            fail.set(false);
            rng.nextBytes(bytes, 1, n);
            assertArrayEquals(expected, bytes);
            assertArrayEquals(new byte[8192], scratch.get().toArray(ValueLayout.JAVA_BYTE));
            fail.set(true);
            assertThrows(RandomGenerationException.class, () -> rng.nextBytes(bytes, 1, n));
            assertArrayEquals(expected, bytes);
            assertArrayEquals(new byte[8192], scratch.get().toArray(ValueLayout.JAVA_BYTE));
        }
    }

    @Test
    @SuppressWarnings("ExtractMethodRecommender")
    void largeHeapRequestsReuseAndWipeBoundedNativeStaging() {
        var scratch = new AtomicReference<MemorySegment>();
        var calls = new AtomicInteger();
        Reader reader =
                (out, size) -> {
                    assertTrue(out.isNative());
                    assertTrue(size <= 8192);
                    var first = scratch.compareAndExchange(null, out);
                    if (first != null) assertEquals(first.address(), out.address());
                    int call = calls.incrementAndGet();
                    out.asSlice(0, size).fill((byte) call);
                    if (call == 5) throw new IllegalStateException("injected partial failure");
                    return size;
                };
        var config =
                SiliconRandom.builder()
                        .sources(Source.OS)
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .configuration();
        var rng = TestSources.select(config, Engine.QUIET, _ -> reader);
        byte[] bytes = new byte[16387];
        rng.generate(bytes, 1, 16385);
        assertEquals(0, bytes[0]);
        assertEquals(0, bytes[16386]);
        for (int i = 0; i < 16385; i++) assertEquals(1 + i / 8192, bytes[i + 1]);
        assertArrayEquals(new byte[8192], scratch.get().toArray(ValueLayout.JAVA_BYTE));
        assertThrows(RandomGenerationException.class, () -> rng.bytes(8193));
        assertArrayEquals(new byte[8192], scratch.get().toArray(ValueLayout.JAVA_BYTE));
        assertEquals(16385, rng.statistics().bytesGenerated());
        assertEquals(1, rng.statistics().failedRequests());
    }

    @Test
    void boundedBigIntegerDegenerateAndInvalidRangesNeverRead() {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        var negative = BigInteger.valueOf(-7);
        assertEquals(BigInteger.ZERO, rng.nextBigInteger(BigInteger.ONE));
        assertEquals(negative, rng.nextBigInteger(negative, negative.add(BigInteger.ONE)));
        assertThrows(IllegalArgumentException.class, () -> rng.nextBigInteger(BigInteger.ZERO));
        assertThrows(IllegalArgumentException.class, () -> rng.nextBigInteger(negative));
        assertThrows(IllegalArgumentException.class, () -> rng.nextBigInteger(negative, negative));
        assertThrows(IllegalArgumentException.class, () -> rng.nextBigInteger(BigInteger.ONE, negative));
        assertEquals(0, provider.calls);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 8, 9, 31, 32, 63, 64, 65, 127, 128, 255, 256, 257, 1024, 4096})
    void boundedBigIntegerUsesMinimumWidthAroundPowersOfTwo(int exponent) {
        var power = BigInteger.ONE.shiftLeft(exponent);
        for (int delta = -1; delta <= 1; delta++) {
            var bound = power.add(BigInteger.valueOf(delta));
            int width = bound.subtract(BigInteger.ONE).bitLength();
            if (width == 0) continue;
            var calls = new AtomicInteger();
            var provider = new SecureRandom() {
                @Override
                public void nextBytes(byte[] bytes) {
                    assertEquals(1, calls.incrementAndGet(), "extra candidate");
                    assertEquals(Math.ceilDiv(width, 8), bytes.length);
                    // Set unused high bits so an excessively wide mask cannot pass unnoticed.
                    Arrays.fill(bytes, (byte) 0);
                    bytes[0] = (byte) (0xff << ((width - 1) % 8));
                }
            };
            assertEquals(BigInteger.ONE.shiftLeft(width - 1), jdk(provider).nextBigInteger(bound));
            assertEquals(1, calls.get());
        }
    }

    @Test
    void boundedBigIntegerRejectsExclusiveEndpointAndWipesEachCandidate() {
        var draws = new AtomicInteger();
        var seen = new AtomicReference<byte[]>();
        var provider = new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                assertEquals(2, bytes.length);
                var previous = seen.getAndSet(bytes);
                if (previous != null) {
                    assertSame(previous, bytes);
                    assertArrayEquals(new byte[2], previous);
                }
                bytes[0] = (byte) 0xff;
                bytes[1] = switch (draws.incrementAndGet()) {
                    case 1 -> 1;  // Masked value 257, exactly the exclusive bound.
                    case 2 -> 0;  // Masked value 256, the last accepted value.
                    default -> throw new AssertionError("Unexpected additional draw");
                };
            }
        };
        var rng = jdk(provider);
        assertEquals(BigInteger.valueOf(127),
                rng.nextBigInteger(BigInteger.valueOf(-129), BigInteger.valueOf(128)));
        assertEquals(2, draws.get());
        assertEquals(4, rng.statistics().bytesGenerated());
        assertArrayEquals(new byte[2], seen.get());
    }

    /**
     * Forces two rejections before a valid sample or a partial provider write.
     *
     * @param failOnThird whether the third draw fails
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void boundedBigIntegerReusesClearedStorageOnEveryRetry(boolean failOnThird) {
        var provider = new SecureRandom() {
            int draws;
            byte[] first;

            @Override
            public void nextBytes(byte[] bytes) {
                assertEquals(512, bytes.length);
                if (first == null) first = bytes;
                assertSame(first, bytes);
                assertArrayEquals(new byte[512], bytes);
                if (++draws > 3) fail("Unexpected additional draw");
                bytes[0] = (byte) 0x80;
                if (draws == 3 && failOnThird) throw new IllegalStateException("Partial candidate");
                bytes[511] = (byte) (3 - draws);
            }
        };
        var rng = jdk(provider);
        var maximum = BigInteger.ONE.shiftLeft(4095);
        var bound = maximum.add(BigInteger.ONE);
        if (failOnThird) {
            assertThrows(RandomGenerationException.class, () -> rng.nextBigInteger(bound));
        } else {
            assertEquals(maximum, rng.nextBigInteger(bound));
        }
        assertEquals(3, provider.draws);
        assertArrayEquals(new byte[512], provider.first);
        assertEquals(3, rng.statistics().generationRequests());
        assertEquals(failOnThird ? 1 : 0, rng.statistics().failedRequests());
        assertEquals(failOnThird ? 1024 : 1536, rng.statistics().bytesGenerated());
    }

    @Test
    void bigIntegerClearsItsTemporaryArrayOnSuccessAndFailure() {
        var provider = new RecordingRandom();
        var rng = jdk(provider);
        assertEquals(BigInteger.valueOf(0x33b), rng.nextBigInteger(10));
        assertArrayEquals(new byte[2], provider.last);
        provider.fail = true;
        assertThrows(RandomGenerationException.class, () -> rng.nextBigInteger(10));
        assertArrayEquals(new byte[2], provider.last);
    }

    @Test
    void oneShotReadNeverRetriesAndClearsScratchEvenOnFailure() {
        var calls = new AtomicInteger();
        var observed = new AtomicReference<MemorySegment>();
        var engine =
                new Engine(
                        Source.RDRAND,
                        (out, n) -> {
                            observed.set(out);
                            out.set(ValueLayout.JAVA_LONG, 0, 42L);
                            return switch (calls.incrementAndGet()) {
                                case 1 -> 0;
                                case 2 -> n;
                                default -> throw new IllegalArgumentException("Injected fault");
                            };
                        },
                        RandomConfig.defaults(),
                        Engine.QUIET);
        assertTrue(engine.tryWord().isEmpty());
        assertEquals(0L, observed.get().get(ValueLayout.JAVA_LONG, 0));
        assertEquals(42L, engine.tryWord().orElseThrow());
        assertEquals(0L, observed.get().get(ValueLayout.JAVA_LONG, 0));
        assertThrows(HardwareFailureException.class, engine::tryWord);
        assertEquals(0L, observed.get().get(ValueLayout.JAVA_LONG, 0));
        assertEquals(3, calls.get());
    }

    @Test
    @SuppressWarnings("ExtractMethodRecommender")
    void lateRetryIsNotIssuedOrCounted() {
        var now = new AtomicLong(Long.MAX_VALUE - 5);
        var calls = new AtomicInteger();
        var config =
                SiliconRandom.builder()
                        .retryStrategy(RetryStrategy.IMMEDIATE)
                        .retryTimeout(Duration.ofNanos(10))
                        .maxRetries(1)
                        .statistics(true)
                        .configuration();
        var listener =
                new RandomListener() {
                    @Override
                    public void onRetry(@NonNull Source source, int attempt) {
                        now.addAndGet(10);
                    }
                };
        var engine =
                new Engine(
                        Source.RDSEED,
                        (_, n) -> calls.incrementAndGet() == 1 ? 0 : n,
                        config,
                        listener,
                        null,
                        now::get);
        assertThrows(GenerationTimeoutException.class, () -> engine.word(true));
        assertEquals(1, calls.get());
        assertEquals(1, engine.statistics().failedRequests());
        assertEquals(0, engine.statistics().hardwareRetries());
    }

    @ParameterizedTest
    @CsvSource({"true,10,true", "false,10,true", "true,9,true", "false,9,true",
                "true,80,false", "false,80,false"})
    void transitionDelayCountsOnlyWhenStalled(boolean fallback, long delay, boolean stall) {
        var clock = new AtomicLong();
        var calls = new AtomicInteger();
        var config =
                SiliconRandom.builder()
                        .retryStrategy(RetryStrategy.IMMEDIATE)
                        .retryTimeout(Duration.ofNanos(10))
                        .maxRetries(1)
                        .statistics(true)
                        .configuration();
        var listener =
                new RandomListener() {
                    @Override
                    public void onFallback(@NonNull Source from, @NonNull Source to) {
                        if (fallback) clock.addAndGet(delay);
                    }

                    @Override
                    public void onRecovery(@NonNull Source from, @NonNull Source to) {
                        if (!fallback) clock.addAndGet(delay);
                    }
                };
        Reader primary = (_, n) -> {
            if (calls.incrementAndGet() > 1) return n;
            if (fallback) return 0;
            return stall ? 8 : n;
        };
        Reader partner = (_, n) -> fallback ? (stall ? 8 : n) : 0;
        var pair = new HardwarePair(
                Source.RDSEED, primary, Source.RDRAND, partner,
                fallback ? Source.RDSEED : Source.RDRAND, clock::get,
                new RecoveryPolicy(16, 16, Duration.ofMillis(1)));
        var engine = new Engine(Source.RDSEED, primary, config, listener, pair, clock::get);
        var target = MemorySegment.ofArray(new byte[16]);
        if (stall && delay >= 10) {
            assertThrows(GenerationTimeoutException.class, () -> engine.generate(target));
            assertEquals(1, calls.get());
            assertEquals(0, engine.statistics().hardwareRetries());
            assertEquals(1, engine.statistics().failedRequests());
        } else {
            assertEquals(stall ? 1 : 0, engine.generate(target).hardwareRetries());
            assertEquals(stall ? 2 : 1, calls.get());
        }
        assertEquals(delay, clock.get());
    }

    @Test
    void rejectedPartnerIsReportedAndNeverSuppliesBytes() {
        var seen = new AtomicReference<SourceInfo>();
        var listener =
                new RandomListener() {
                    @Override
                    public void onSourceUnavailable(@NonNull SourceInfo info) {
                        assertTrue(seen.compareAndSet(null, info));
                    }
                };
        var primary = new AtomicInteger();
        var fallback = new AtomicInteger();
        var config =
                SiliconRandom.builder()
                        .sources(Source.RNDRRS, Source.RNDR)
                        .dynamicFallback(true)
                        .startupCheck(StartupCheck.EXTENDED)
                        .maxRetries(0)
                        .configuration();
        var rng =
                TestSources.select(
                        config,
                        listener,
                        source ->
                                (out, n) -> {
                                    if (source == Source.RNDRRS) {
                                        int value = primary.incrementAndGet();
                                        if (value > 16) return 0;
                                        out.set(ValueLayout.JAVA_LONG, 0, value);
                                    } else {
                                        fallback.incrementAndGet();
                                        out.set(ValueLayout.JAVA_LONG, 0, 3);
                                    }
                                    return n;
                                });
        assertEquals(Source.RNDRRS, rng.source());
        assertFalse(rng.usedFallback());
        assertEquals(Source.RNDR, seen.get().source());
        assertEquals(Availability.STARTUP_PROBE_FAILED, seen.get().availability());
        assertTrue(seen.get().diagnostic().isPresent());
        assertThrows(RetryLimitExceededException.class, rng::nextLong);
        assertEquals(4, fallback.get());
    }
}
