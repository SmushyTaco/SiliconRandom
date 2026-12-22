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
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.platform.FailureStage;
import com.smushytaco.siliconrandom.report.GenerationReport;
import com.smushytaco.siliconrandom.report.HealthStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class ProbeAndDestinationTest {
    private static SiliconRandom generator(Source source, Reader reader) {
        var config =
                SiliconRandom.builder()
                        .sources(source)
                        .statistics(true)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        return TestSources.select(config, Engine.QUIET, ignored -> reader);
    }

    @ParameterizedTest
    @EnumSource(value = Source.class, names = {"OS", "JDK", "RDSEED"})
    void terminalErrorTakesPrecedenceOverSuccessfulReads(Source source) {
        for (int failureAt : new int[] {1, 2, 16}) {
            var calls = new AtomicInteger();
            var rng =
                    generator(
                            source,
                            (out, size) -> {
                                if (calls.incrementAndGet() == failureAt)
                                    throw new IllegalStateException("injected failure");
                                out.asSlice(0, size).fill((byte) 1);
                                return size;
                            });
            var before = rng.statistics();
            var result = rng.probe();
            assertEquals(HealthStatus.FAILED, result.status());
            assertEquals(failureAt, calls.get());
            assertEquals(failureAt - 1, result.successfulReads());
            assertEquals(1, result.failedReads());
            assertTrue(result.diagnostic().isPresent());
            assertEquals(FailureStage.HEALTH_PROBE, result.failure().orElseThrow().stage());
            assertEquals(before, rng.statistics());
        }
    }

    @ParameterizedTest
    @CsvSource({"0, HEALTHY", "1, DEGRADED", "16, FAILED"})
    void probeSamplesOnlyThePreferredReader(int misses, HealthStatus status) {
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .statistics(true)
                        .startupCheck(StartupCheck.NONE)
                        .configuration();
        var calls = new AtomicInteger();
        Reader preferred =
                (out, size) -> {
                    if (calls.getAndIncrement() < misses) return 0;
                    out.asSlice(0, size).fill((byte) 2);
                    return size;
                };
        Reader partner = (_, _) -> fail("Unexpected fallback during probe");
        var rng =
                TestSources.select(
                        config, Engine.QUIET, s -> s == Source.RDSEED ? preferred : partner);
        var before = rng.statistics();
        var result = rng.probe();
        assertEquals(status, result.status());
        assertEquals(16 - misses, result.successfulReads());
        assertEquals(misses, result.failedReads());
        assertTrue(result.diagnostic().isEmpty());
        assertTrue(result.failure().isEmpty());
        assertTrue(result.failureReason().isEmpty());
        assertEquals(Source.RDSEED, rng.activeSource());
        assertEquals(before, rng.statistics());
    }

    @Test
    void emptyDestinationsStillRequireWriteAccess() throws Exception {
        var rng = generator(Source.OS, (_, _) -> fail("Unexpected backend call"));
        var before = rng.statistics();
        var readOnly = MemorySegment.ofArray(new byte[0]).asReadOnly();
        assertThrows(IllegalArgumentException.class, () -> rng.nextBytes(readOnly));
        assertThrows(IllegalArgumentException.class, () -> rng.generate(readOnly));
        var buffer = ByteBuffer.allocate(0).asReadOnlyBuffer();
        assertThrows(ReadOnlyBufferException.class, () -> rng.nextBytes(buffer));
        assertThrows(ReadOnlyBufferException.class, () -> rng.generate(buffer));

        MemorySegment empty;
        try (var arena = Arena.ofConfined();
                var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            empty = arena.allocate(1).asSlice(1, 0);
            pool.submit(() -> {
                assertThrows(WrongThreadException.class, () -> rng.nextBytes(empty, 0, 0));
                assertThrows(WrongThreadException.class, () -> rng.generate(empty));
            }).get();
        }
        assertThrows(IllegalStateException.class, () -> rng.nextBytes(empty, 0, 0));
        assertThrows(IllegalStateException.class, () -> rng.generate(empty));
        assertEquals(before, rng.statistics());
    }

    @Test
    void validEmptyRequestsDoNoWork() {
        var rng = generator(Source.OS, (_, _) -> fail("Unexpected backend call"));
        var before = rng.statistics();
        var bytes = new byte[] {7};
        var segment = MemorySegment.ofArray(bytes);
        var buffer = ByteBuffer.wrap(bytes).position(1);
        var zero = new GenerationReport(0, Map.of(), 0, 0, 0, 0, Duration.ZERO);
        rng.nextBytes(segment, 1, 0);
        rng.nextBytes(bytes, 1, 0);
        rng.nextBytes(buffer);
        assertEquals(zero, rng.generate(segment.asSlice(1, 0)));
        assertEquals(zero, rng.generate(new byte[0]));
        assertEquals(zero, rng.generate(bytes, 1, 0));
        assertEquals(zero, rng.generate(buffer));
        assertEquals(1, buffer.position());
        assertEquals(7, bytes[0]);
        assertEquals(before, rng.statistics());
    }
}
