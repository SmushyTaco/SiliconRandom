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
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies array and heap buffer boundaries and per-request attribution using synthetic readers. */
class ArrayRangeTest {
    private static SiliconRandom generator(Source source, Reader reader) {
        var policy = SiliconRandom.builder().sources(source).statistics(true)
                .startupCheck(StartupCheck.NONE).configuration();
        return TestSources.select(policy, Engine.QUIET, ignored -> reader);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rangeFillsPreserveBothGuardsAcrossBatches(boolean virtual) throws Exception {
        try (var worker = Executors.newSingleThreadExecutor(
                virtual ? Thread.ofVirtual().factory() : Thread.ofPlatform().factory())) {
            worker.submit(() -> {
                int limit = virtual ? 65536 : 8192;
                for (int size : new int[] {0, 1, 7, 8, 9, limit - 1, limit, limit + 1, 2 * limit + 3}) {
                    checkRange(size, limit);
                }
                checkFailure(limit, virtual);
            }).get();
        }
    }

    private static void checkRange(int size, int limit) {
        var calls = new AtomicInteger();
        var rng = generator(Source.OS, (out, count) -> {
            assertTrue(out.isNative());
            out.asSlice(0, count).fill((byte) calls.incrementAndGet());
            return count;
        });
        var bytes = new byte[size + 16];
        var expected = new byte[bytes.length];
        Arrays.fill(expected, (byte) -1);
        for (int i = 0; i < size; i++) expected[13 + i] = (byte) (1 + i / limit);

        Arrays.fill(bytes, (byte) -1);
        rng.nextBytes(bytes, 13, size);
        assertArrayEquals(expected, bytes);
        calls.set(0);
        Arrays.fill(bytes, (byte) -1);
        var report = rng.generate(bytes, 13, size);
        assertArrayEquals(expected, bytes);
        assertEquals(size, report.bytesGenerated());
        assertEquals(size, report.bytesFrom(Source.OS));
        assertEquals(2L * size, rng.statistics().bytesGenerated());
        assertEquals(size == 0 ? 0 : 2, rng.statistics().generationRequests());

        // Split the same offset across a slice and its cursor. Keep padding beyond the limit.
        var view = ByteBuffer.wrap(bytes).position(5).slice().position(8).limit(8 + size).mark();
        for (boolean measured : new boolean[] {false, true}) {
            calls.set(0);
            Arrays.fill(bytes, (byte) -1);
            var buffer = view.duplicate();
            if (measured) {
                var result = rng.generate(buffer);
                assertEquals(size, result.bytesGenerated());
                assertEquals(size, result.bytesFrom(Source.OS));
            } else {
                rng.nextBytes(buffer);
            }
            assertArrayEquals(expected, bytes);
            assertEquals(8 + size, buffer.limit());
            assertEquals(buffer.limit(), buffer.position());
            assertEquals(8, buffer.reset().position());
            assertEquals(8, view.position());
        }
        assertEquals(4L * size, rng.statistics().bytesGenerated());
        assertEquals(size == 0 ? 0 : 4, rng.statistics().generationRequests());
    }

    private static void checkFailure(int limit, boolean virtual) {
        var scratch = new AtomicReference<MemorySegment>();
        var rng = generator(Source.OS, (out, count) -> {
            scratch.set(out);
            out.asSlice(0, count).fill((byte) 4);
            if (count < limit) throw new IllegalStateException("Failed final batch");
            return count;
        });
        var bytes = new byte[limit + 8];
        var expected = bytes.clone();
        Arrays.fill(expected, 3, 3 + limit, (byte) 4);
        for (boolean report : new boolean[] {false, true}) {
            Arrays.fill(bytes, (byte) 0);
            Executable fillArray = report
                    ? () -> rng.generate(bytes, 3, limit + 1)
                    : () -> rng.nextBytes(bytes, 3, limit + 1);
            assertThrows(RandomGenerationException.class, fillArray);
            assertArrayEquals(expected, bytes);
            if (virtual) assertFalse(scratch.get().scope().isAlive());
            else assertArrayEquals(new byte[limit], scratch.get().toArray(ValueLayout.JAVA_BYTE));

            Arrays.fill(bytes, (byte) 0);
            var view = ByteBuffer.wrap(bytes).position(1).slice().position(2).limit(limit + 3).mark();
            Executable fillView = report ? () -> rng.generate(view) : () -> rng.nextBytes(view);
            assertThrows(RandomGenerationException.class, fillView);
            assertEquals(2, view.position());
            assertEquals(limit + 3, view.limit());
            assertEquals(2, view.reset().position());
            assertArrayEquals(expected, bytes);
        }
        assertEquals(4, rng.statistics().failedRequests());
        assertEquals(0, rng.statistics().bytesGenerated());
        assertTrue(rng.sourcesUsed().isEmpty());
    }

    @Test
    void rangeChecksPrecedeReadsAndAccountingEvenForEmptyRequests() {
        var rng = generator(Source.OS, (_, _) -> fail("Unexpected read"));
        var bytes = new byte[8];
        var readOnly = ByteBuffer.wrap(bytes).position(2).slice().position(1).asReadOnlyBuffer();
        assertThrows(ReadOnlyBufferException.class, () -> rng.nextBytes(readOnly));
        assertThrows(ReadOnlyBufferException.class, () -> rng.generate(readOnly));
        assertEquals(1, readOnly.position());
        rng.nextBytes(bytes, bytes.length, 0);
        assertEquals(0, rng.generate(bytes, bytes.length, 0).bytesGenerated());
        for (var range : new int[][] {{-1, 0}, {0, -1}, {9, 0}, {1, 8},
                {1, Integer.MAX_VALUE}, {Integer.MAX_VALUE, 1}}) {
            assertThrows(IndexOutOfBoundsException.class, () -> rng.nextBytes(bytes, range[0], range[1]));
            assertThrows(IndexOutOfBoundsException.class, () -> rng.generate(bytes, range[0], range[1]));
        }
        assertEquals(0, rng.statistics().generationRequests());
    }

    @Test
    void jdkReportsPreserveWholeArrayIdentityAndStageOnlyTheSlice() {
        var seen = new AtomicReference<byte[]>();
        var provider = new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                seen.set(bytes);
                Arrays.fill(bytes, (byte) 6);
            }
        };
        var rng = generator(Source.JDK, new JdkReader(provider));
        var bytes = new byte[8193];
        assertEquals(bytes.length, rng.generate(bytes).bytesFrom(Source.JDK));
        assertSame(bytes, seen.get());
        Arrays.fill(bytes, (byte) 0);
        assertEquals(7, rng.generate(bytes, 1, 7).bytesFrom(Source.JDK));
        assertArrayEquals(new byte[7], seen.get());
        var expected = new byte[bytes.length];
        Arrays.fill(expected, 1, 8, (byte) 6);
        assertArrayEquals(expected, bytes);

        rng.nextBytes(ByteBuffer.wrap(bytes));
        assertSame(bytes, seen.get());
        Arrays.fill(bytes, (byte) 0);
        var view = ByteBuffer.wrap(bytes).position(1).slice().position(2).limit(9);
        assertEquals(7, rng.generate(view).bytesFrom(Source.JDK));
        assertArrayEquals(new byte[7], seen.get());
        Arrays.fill(expected, (byte) 0);
        Arrays.fill(expected, 3, 10, (byte) 6);
        assertArrayEquals(expected, bytes);
    }

    /** Exercise a full block and a failing tail with a nonzero array offset and position. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void jdkRangeFailureClearsBothBlocksAndPreservesGuards(boolean virtual) throws Exception {
        try (var worker = Executors.newSingleThreadExecutor(
                virtual ? Thread.ofVirtual().factory() : Thread.ofPlatform().factory())) {
            worker.submit(() -> {
                for (boolean report : new boolean[] {false, true}) {
                    var blocks = new java.util.ArrayList<byte[]>();
                    var fault = new IllegalStateException("Tail failed");
                    var provider = new SecureRandom() {
                        @Override
                        public void nextBytes(byte[] bytes) {
                            blocks.add(bytes);
                            Arrays.fill(bytes, (byte) 71);
                            if (blocks.size() == 2) throw fault;
                        }
                    };
                    var rng = generator(Source.JDK, new JdkReader(provider));
                    var array = new byte[8209];
                    var view = ByteBuffer.wrap(array).position(5).slice().position(8).limit(8201);
                    Executable fillRange = report
                            ? () -> rng.generate(view)
                            : () -> rng.nextBytes(array, 13, 8193);
                    var error = assertThrows(RandomGenerationException.class, fillRange);
                    assertSame(fault, error.getCause());
                    assertEquals(8, view.position());
                    assertEquals(2, blocks.size());
                    assertArrayEquals(new byte[8192], blocks.getFirst());
                    assertArrayEquals(new byte[1], blocks.getLast());
                    var expected = new byte[array.length];
                    Arrays.fill(expected, 13, 13 + 8192, (byte) 71);
                    assertArrayEquals(expected, array);
                    assertEquals(1, rng.statistics().failedRequests());
                    assertEquals(0, rng.statistics().bytesGenerated());
                    assertTrue(rng.sourcesUsed().isEmpty());
                }
            }).get();
        }
    }

    @Test
    void invalidAndEmptyJdkRangesNeverReachTheProvider() {
        var rng = generator(Source.JDK, new JdkReader(new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                fail("Unexpected provider call");
            }
        }));
        var data = new byte[16];
        rng.nextBytes(data, data.length, 0);
        assertEquals(0, rng.generate(data, 0, 0).bytesGenerated());
        assertThrows(IndexOutOfBoundsException.class, () -> rng.generate(data, 1, Integer.MAX_VALUE));
        assertThrows(IndexOutOfBoundsException.class, () -> rng.nextBytes(data, -1, 1));
        assertEquals(0, rng.statistics().generationRequests());
    }
}
