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

import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.listener.RandomListener;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

import static org.junit.jupiter.api.Assertions.*;

class ConcurrentGenerationTest {
    private static final int ITERATIONS = 256;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Timeout(120)
    void sharedGeneratorKeepsRequestsIsolated(boolean virtual) throws Exception {
        int workers = virtual ? 32 : 8;
        var tag = new ThreadLocal<Byte>();
        var sequence = new AtomicInteger();
        var switches = new LongAdder();
        var recoveries = new LongAdder();
        var contributions = new LongAdder();
        var total = new LongAdder();
        var attempts = new LongAdder();
        var listener =
                new RandomListener() {
                    @Override
                    public void onFallback(@NonNull Source from, @NonNull Source to) {
                        switches.increment();
                    }

                    @Override
                    public void onRecovery(@NonNull Source from, @NonNull Source to) {
                        recoveries.increment();
                    }
                };
        Reader primary =
                (out, n) -> {
                    int count =
                            switch (sequence.getAndIncrement() % 5) {
                                case 0 -> 0;
                                case 1 -> Math.min(8, n);
                                default -> n;
                            };
                    out.asSlice(0, count).fill(tag.get());
                    return count;
                };
        Reader alternate =
                (out, n) -> {
                    out.asSlice(0, n).fill((byte) -tag.get());
                    return n;
                };
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .configuration();
        var rng =
                TestSources.select(
                        config, listener, s -> s == Source.RDSEED ? primary : alternate);
        var ready = new CountDownLatch(workers);
        var start = new CountDownLatch(1);
        try (var pool =
                virtual
                        ? Executors.newVirtualThreadPerTaskExecutor()
                        : Executors.newFixedThreadPool(workers)) {
            var jobs = new ArrayList<Future<?>>();
            for (int worker = 1; worker <= workers; worker++) {
                byte id = (byte) worker;
                jobs.add(
                        pool.submit(() -> {
                            tag.set(id);
                            ready.countDown();
                            try {
                                assertTrue(start.await(30, TimeUnit.SECONDS));
                                var direct = ByteBuffer.allocateDirect(65555);
                                for (int i = 0; i < ITERATIONS; i++) {
                                    int n =
                                            switch (i % 64) {
                                                case 0, 1 -> 65553;
                                                case 2, 3 -> 8192;
                                                case 4, 5 -> 8193;
                                                default -> 1 + (i * 17 + id) % 257;
                                            };
                                    var buf =
                                            i % 2 == 0
                                                    ? ByteBuffer.allocate(n + 2)
                                                    : direct.clear();
                                    buf.put(0, (byte) 99)
                                            .put(n + 1, (byte) 99)
                                            .position(1)
                                            .limit(n + 1);
                                    var report = rng.generate(buf);
                                    assertEquals(n + 1, buf.position());
                                    buf.clear();
                                    assertEquals(99, buf.get(0));
                                    assertEquals(99, buf.get(n + 1));
                                    int fresh = 0;
                                    for (int j = 1; j <= n; j++) {
                                        byte value = buf.get(j);
                                        if (value == id) fresh++;
                                        else if (value != -id)
                                            fail("Unexpected output for worker " + id);
                                    }
                                    assertEquals(n, report.bytesGenerated());
                                    assertEquals(fresh, report.bytesFrom(Source.RDSEED));
                                    assertEquals(n - fresh, report.bytesFrom(Source.RDRAND));
                                    contributions.add(fresh);
                                    total.add(n);
                                    attempts.add(report.hardwareAttempts());
                                }
                            } finally {
                                tag.remove();
                            }
                            return null;
                        }));
            }
            try {
                assertTrue(ready.await(30, TimeUnit.SECONDS));
            } finally {
                start.countDown();
            }
            for (var job : jobs) job.get(60, TimeUnit.SECONDS);
        }
        var stats = rng.statistics();
        assertEquals(workers * ITERATIONS, stats.generationRequests());
        assertEquals(0, stats.failedRequests());
        assertEquals(total.sum(), stats.bytesGenerated());
        assertEquals(contributions.sum(), stats.bytesFrom(Source.RDSEED));
        assertEquals(total.sum() - contributions.sum(), stats.bytesFrom(Source.RDRAND));
        assertEquals(attempts.sum(), stats.hardwareAttempts());
        assertTrue(switches.sum() > 0 && recoveries.sum() > 0);
        assertEquals(switches.sum(), stats.fallbackEvents());
        assertEquals(recoveries.sum(), stats.recoveryEvents());
        assertEquals(
                rng.activeSource() == Source.RDRAND ? 1 : 0, switches.sum() - recoveries.sum());
    }
}
