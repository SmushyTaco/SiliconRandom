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
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.HardwareFailureException;
import com.smushytaco.siliconrandom.listener.RandomListener;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises a second request changing the recovery window during a stall. */
@Timeout(30)
class RetryRoundTest {
    private static final RecoveryPolicy POLICY = new RecoveryPolicy(16, 16, Duration.ofMinutes(1));

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void recheckUsesTheSameRetryRound(boolean otherThread) {
        var ref = new AtomicReference<SiliconRandom>();
        var inside = new AtomicBoolean();
        var callbacks = new AtomicInteger();
        var primaryCalls = new AtomicInteger();
        var alternateCalls = new AtomicInteger();
        Reader primary =
                (out, n) -> {
                    if (inside.get() || primaryCalls.incrementAndGet() == 1) return 0;
                    out.asSlice(0, n).fill((byte) 1);
                    return n;
                };
        Reader partner =
                (out, n) -> {
                    if (!inside.get()) {
                        alternateCalls.incrementAndGet();
                        return 0;
                    }
                    out.asSlice(0, n).fill((byte) 2);
                    return n;
                };
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .statistics(true)
                        .startupCheck(StartupCheck.NONE)
                        .maxRetries(1)
                        .retryStrategy(RetryStrategy.IMMEDIATE)
                        .retryTimeout(Duration.ofSeconds(20))
                        .recoveryPolicy(POLICY)
                        .configuration();
        var listener =
                new RandomListener() {
                    @Override
                    public void onRetry(@NonNull Source source, int attempt) {
                        assertEquals(1, callbacks.incrementAndGet());
                        assertEquals(1, attempt);
                        inside.set(true);
                        try {
                            var rng = ref.get();
                            long word =
                                    otherThread
                                            ? CompletableFuture.supplyAsync(rng::nextLong).join()
                                            : rng.nextLong();
                            assertEquals(0x0202020202020202L, word);
                        } finally {
                            inside.set(false);
                        }
                    }
                };
        var rng = TestSources.select(config, listener, s -> s == Source.RDSEED ? primary : partner);
        ref.set(rng);
        var report = rng.generate(new byte[8]);
        assertEquals(2, primaryCalls.get());
        assertEquals(2, alternateCalls.get());
        assertEquals(4, report.hardwareAttempts());
        assertEquals(1, report.hardwareRetries());
        assertEquals(1, rng.statistics().hardwareRetries());
        assertEquals(2, rng.statistics().generationRequests());
        assertEquals(8, report.bytesFrom(Source.RDSEED));
    }

    @Test
    void replacementWindowCannotRedirectAnImmediateRecheck() {
        var calls = new AtomicInteger();
        Reader primary = (_, n) -> calls.incrementAndGet() == 3 ? n : 0;
        var alternate = new AtomicInteger();
        Reader partner = (_, n) -> alternate.incrementAndGet() == 2 ? 0 : n;
        var pair =
                new HardwarePair(
                        Source.RDSEED, primary, Source.RDRAND, partner, Source.RDSEED,
                        () -> 0L, POLICY);
        var out = MemorySegment.ofArray(new byte[8]);
        var current = new HardwarePair.Batch();
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        // This request consumes the existing allowance but gets no bytes.
        assertEquals(0, pair.read(out, 8, current).fallbackBytes);
        // Another request opens a fresh window before this one can continue.
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        assertEquals(8, pair.read(out, 8, current).preferredBytes);
        assertEquals(3, alternate.get());
    }

    @Test
    @SuppressWarnings("java:S2093")
    void lateReservationCannotChargeAReplacementWindow() throws Exception {
        var now = new AtomicLong();
        var pause = new AtomicBoolean();
        var captured = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var attempts = new AtomicInteger();
        var failure = new HardwareFailureException(Source.RDSEED, "Recheck after window replacement");
        Reader primary = (_, n) -> switch (attempts.incrementAndGet()) {
            case 1, 2 -> 0;
            case 3 -> throw failure;
            default -> n;
        };
        var pair = new HardwarePair(
                Source.RDSEED, primary, Source.RDRAND, (_, n) -> n, Source.RDSEED,
                () -> {
                    long time = now.get();
                    if (pause.compareAndSet(true, false)) {
                        captured.countDown();
                        try {
                            assertTrue(resume.await(10, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(interrupted);
                        }
                    }
                    return time;
                }, POLICY);
        var out = MemorySegment.ofArray(new byte[8]);
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        try (var worker = Executors.newSingleThreadExecutor()) {
            // Pause after capturing the old allowance but before reserving its last eight bytes.
            pause.set(true);
            var late = worker.submit(() -> {
                var lateOut = MemorySegment.ofArray(new byte[8]);
                try (var batch = new HardwarePair.Batch()) {
                    return assertThrows(HardwareFailureException.class, () -> pair.read(lateOut, 8, batch));
                }
            });
            try {
                assertTrue(captured.await(10, TimeUnit.SECONDS));
                now.set(POLICY.maximumDelay().toNanos());
                assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
            } finally {
                resume.countDown();
            }
            // The old claim must trigger a fresh primary attempt. Its failure leaves the new
            // allowance intact so the next caller can still spend exactly eight bytes.
            assertSame(failure, late.get(10, TimeUnit.SECONDS));
        }
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).preferredBytes);
        assertEquals(4, attempts.get());
    }

    @Test
    void overlappingReservationsCannotSpendTheSameAllowance() throws Exception {
        var probes = new AtomicInteger();
        Reader primary = (_, n) -> probes.incrementAndGet() == 1 ? 0 : n;
        var start = new CyclicBarrier(8);
        var finishReads = new CyclicBarrier(8);
        Reader partner =
                (_, n) -> {
                    if (n == 1) finishReads.await(10, TimeUnit.SECONDS);
                    return n;
                };
        var pair =
                new HardwarePair(
                        Source.RDSEED, primary, Source.RDRAND, partner, Source.RDSEED,
                        () -> 0L, POLICY);
        var initial = pair.read(MemorySegment.ofArray(new byte[8]), 8, new HardwarePair.Batch());
        assertEquals(8, initial.fallbackBytes);
        try (var pool = Executors.newFixedThreadPool(8)) {
            var results = new java.util.ArrayList<Future<Integer>>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    var out = MemorySegment.ofArray(new byte[1]);
                    return pair.read(out, 1, new HardwarePair.Batch()).fallbackBytes;
                }));
            }
            for (var result : results) assertEquals(1, result.get());
        }
        var last = pair.read(MemorySegment.ofArray(new byte[1]), 1, new HardwarePair.Batch());
        assertEquals(1, last.preferredBytes);
        assertEquals(2, probes.get());
    }
}
