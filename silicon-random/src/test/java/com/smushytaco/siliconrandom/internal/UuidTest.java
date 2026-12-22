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

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.ProviderException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies selective UUID batching without requiring any particular CPU or OS service. */
class UuidTest {
    private static final long HIGH = 0x1122334455667788L;
    private static final long LOW = 0xffeeddccbbaa9988L;
    private static final UUID EXPECTED = UUID.fromString("11223344-5566-4788-bfee-ddccbbaa9988");

    private static SiliconRandom generator(Source source, Reader reader) {
        var config = SiliconRandom.builder().sources(source).statistics(true)
                .startupCheck(StartupCheck.NONE).configuration();
        return TestSources.select(config, Engine.QUIET, ignored -> reader);
    }

    /** Verifies both halves, their order and the two fixed UUID fields. */
    @Test
    void osBatchesOnlyOnPlatformThreads() throws Exception {
        checkNativeRequests(Source.OS, 1);
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            worker.submit(() -> checkNativeRequests(Source.OS, 2)).get(5, TimeUnit.SECONDS);
        }
    }

    /** Each instruction keeps its existing independent retry and statistics boundary. */
    @Test
    void hardwareStillUsesSeparateWords() {
        checkNativeRequests(Source.RDSEED, 2);
        checkNativeRequests(Source.RDRAND, 2);
        checkNativeRequests(Source.RNDRRS, 2);
        checkNativeRequests(Source.RNDR, 2);
    }

    private static void checkNativeRequests(Source source, int requests) {
        var calls = new AtomicInteger();
        var scratch = new AtomicReference<MemorySegment>();
        var rng = generator(source, (out, size) -> {
            scratch.set(out);
            assertEquals(16 / requests, size);
            out.set(ValueLayout.JAVA_LONG, 0, calls.getAndIncrement() == 0 ? HIGH : LOW);
            if (size == 16) out.set(ValueLayout.JAVA_LONG, 8, LOW);
            return size;
        });
        assertEquals(EXPECTED, rng.nextUUID());
        assertEquals(requests, calls.get());
        assertEquals(requests, rng.statistics().generationRequests());
        assertEquals(16, rng.statistics().bytesFrom(source));
        assertArrayEquals(new byte[16 / requests], scratch.get().toArray(ValueLayout.JAVA_BYTE));
    }

    /** The JDK can fill an exact 16-byte heap array on either thread type. */
    @Test
    void jdkWipesOneBufferOnSuccessAndFailure() throws Exception {
        checkJdk();
        try (var worker = Executors.newVirtualThreadPerTaskExecutor()) {
            worker.submit(UuidTest::checkJdk).get(5, TimeUnit.SECONDS);
        }
    }

    private static void checkJdk() {
        var provider = new SecureRandom() {
            byte[] last;
            int calls;

            @Override
            public void nextBytes(byte[] bytes) {
                assertEquals(16, bytes.length);
                last = bytes;
                var buffer = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder()).putLong(HIGH);
                if (++calls == 2) throw new ProviderException("Partial UUID");
                buffer.putLong(LOW);
            }
        };
        var rng = generator(Source.JDK, new JdkReader(provider));
        assertEquals(EXPECTED, rng.nextUUID());
        assertArrayEquals(new byte[16], provider.last);
        assertThrows(RandomGenerationException.class, rng::nextUUID);
        assertArrayEquals(new byte[16], provider.last);
        assertEquals(2, provider.calls);
        assertEquals(2, rng.statistics().generationRequests());
        assertEquals(1, rng.statistics().failedRequests());
        assertEquals(16, rng.statistics().bytesGenerated());
    }

    /** Shared generators must isolate the workers' scratch buffers and count every UUID. */
    @Test
    void sharedJdkGeneratorCountsOneRequestPerUuid() throws Exception {
        var rng = SiliconRandom.builder().sources(Source.JDK).statistics(true).build();
        try (var pool = Executors.newFixedThreadPool(4)) {
            var tasks = new ArrayList<Future<?>>();
            for (int worker = 0; worker < 4; worker++) {
                tasks.add(pool.submit(() -> {
                    for (int i = 0; i < 1000; i++) {
                        var id = rng.nextUUID();
                        assertEquals(4, id.version());
                        assertEquals(2, id.variant());
                    }
                }));
            }
            for (var task : tasks) task.get(30, TimeUnit.SECONDS);
        }
        assertEquals(4000, rng.statistics().generationRequests());
        assertEquals(64000, rng.statistics().bytesFrom(Source.JDK));
    }

    /** A nested UUID cannot overwrite the outer buffer or strand it after an exception. */
    @Test
    void nestedNativeDrawIsIsolatedAndFailedFillIsWiped() {
        var scratch = new AtomicReference<MemorySegment>();
        var nested = generator(Source.OS, (out, size) -> {
            assertNotEquals(scratch.get().address(), out.address());
            out.fill((byte) 0x33);
            return size;
        });
        var calls = new AtomicInteger();
        var rng = generator(Source.OS, (out, size) -> {
            scratch.set(out);
            out.set(ValueLayout.JAVA_LONG, 0, HIGH);
            nested.nextUUID();
            if (calls.getAndIncrement() == 0) throw new IllegalStateException("Partial UUID");
            out.set(ValueLayout.JAVA_LONG, 8, LOW);
            return size;
        });
        assertThrows(RandomGenerationException.class, rng::nextUUID);
        assertArrayEquals(new byte[16], scratch.get().toArray(ValueLayout.JAVA_BYTE));
        assertEquals(0, rng.statistics().bytesGenerated());
        assertEquals(EXPECTED, rng.nextUUID());
        assertArrayEquals(new byte[16], scratch.get().toArray(ValueLayout.JAVA_BYTE));
    }
}
