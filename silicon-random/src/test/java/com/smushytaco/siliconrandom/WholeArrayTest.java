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
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises whole-array staging independently of actual CPU and OS availability. */
class WholeArrayTest {
    private static SiliconRandom generator(Reader reader) {
        var policy = SiliconRandom.builder().sources(Source.OS)
                .startupCheck(StartupCheck.NONE).statistics(true).configuration();
        return TestSources.select(policy, Engine.QUIET, ignored -> reader);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void copiesOnlyCompletedBatchesAndCleansUpOnFailure(boolean virtual) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor(
                virtual ? Thread.ofVirtual().factory() : Thread.ofPlatform().factory())) {
            executor.submit(() -> {
                int limit = virtual ? 65536 : 8192;
                for (int size : new int[] {0, 1, 7, 8, 9, 32, limit - 1, limit, limit + 1, 2 * limit + 3}) {
                    checkFill(size, limit, virtual);
                }
                checkFailure(limit, virtual);
            }).get();
        }
    }

    private static void checkFill(int size, int limit, boolean virtual) {
        var calls = new AtomicInteger();
        var scratch = new AtomicReference<MemorySegment>();
        var rng = generator((out, count) -> {
            assertTrue(out.isNative());
            assertTrue(count > 0 && count <= limit);
            scratch.set(out);
            out.asSlice(0, count).fill((byte) calls.incrementAndGet());
            return count;
        });
        var expected = new byte[size];
        for (int i = 0; i < size; i++) expected[i] = (byte) (1 + i / limit);
        var bytes = new byte[size];
        for (int mode = 0; mode < 3; mode++) {
            Arrays.fill(bytes, (byte) -1);
            calls.set(0);
            if (mode == 0) rng.nextBytes(bytes);
            else if (mode == 1) rng.nextBytes(bytes, 0, size);
            else assertEquals(size == 0 ? Set.of() : Set.of(Source.OS), rng.nextBytesWithSources(bytes));
            assertArrayEquals(expected, bytes);
            assertEquals(Math.ceilDiv(size, limit), calls.get());
            if (size > 0) checkCleanup(scratch.get(), virtual);
        }
        assertEquals(3L * size, rng.statistics().bytesGenerated());
        assertEquals(size == 0 ? 0 : 3, rng.statistics().generationRequests());
    }

    private static void checkFailure(int limit, boolean virtual) {
        var calls = new AtomicInteger();
        var scratch = new AtomicReference<MemorySegment>();
        var rng = generator((out, count) -> {
            scratch.set(out);
            out.asSlice(0, count).fill((byte) 1);
            if (calls.incrementAndGet() == 2) throw new IllegalStateException("Partial write");
            return count;
        });
        var bytes = new byte[limit + 1];
        Arrays.fill(bytes, (byte) 9);
        assertThrows(RandomGenerationException.class, () -> rng.nextBytesWithSources(bytes));
        assertEquals(1, bytes[limit - 1]);
        assertEquals(9, bytes[limit]);
        assertTrue(rng.sourcesUsed().isEmpty());
        assertEquals(0, rng.statistics().bytesGenerated());
        assertEquals(1, rng.statistics().failedRequests());
        checkCleanup(scratch.get(), virtual);
    }

    private static void checkCleanup(MemorySegment scratch, boolean virtual) {
        if (virtual) assertFalse(scratch.scope().isAlive());
        else assertArrayEquals(new byte[8192], scratch.toArray(ValueLayout.JAVA_BYTE));
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void invalidArrayInputsNeverReachTheReader() {
        var rng = generator((_, _) -> fail("Unexpected read"));
        assertThrows(NullPointerException.class, () -> rng.nextBytes((byte[]) null));
        assertThrows(NullPointerException.class, () -> rng.nextBytesWithSources(null));
        assertThrows(IndexOutOfBoundsException.class, () -> rng.nextBytes(new byte[8], 1, 8));
        assertEquals(0, rng.statistics().generationRequests());
    }
}
