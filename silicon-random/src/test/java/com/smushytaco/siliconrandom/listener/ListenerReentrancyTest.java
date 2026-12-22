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

package com.smushytaco.siliconrandom.listener;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ListenerReentrancyTest {
    private static Reader constant(byte value) {
        return (out, size) -> {
            out.asSlice(0, size).fill(value);
            return size;
        };
    }

    private static SiliconRandom alternating(RandomListener listener) {
        var calls = new AtomicInteger();
        Reader primary =
                (out, size) ->
                        calls.getAndIncrement() % 2 == 0
                                ? 0
                                : constant((byte) 0x11).read(out, size);
        var config =
                SiliconRandom.builder()
                        .sources(Source.RDSEED, Source.RDRAND)
                        .dynamicFallback(true)
                        .startupCheck(StartupCheck.NONE)
                        .statistics(true)
                        .configuration();
        return TestSources.select(
                config, listener, s -> s == Source.RDSEED ? primary : constant((byte) 0x22));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nestedGeneratorPreservesOuterFallbackAndRecovery(boolean scalar) {
        var inner =
                TestSources.select(
                        SiliconRandom.builder()
                                .sources(Source.OS)
                                .startupCheck(StartupCheck.NONE)
                                .configuration(),
                        Engine.QUIET,
                        _ -> constant((byte) 0x33));
        var callbacks = new AtomicInteger();
        var rng =
                alternating(
                        new RandomListener() {
                            private void nested() {
                                callbacks.incrementAndGet();
                                assertEquals(0x3333333333333333L, inner.nextLong());
                                var bytes = inner.bytes(8192);
                                assertEquals(0x33, bytes[0]);
                                assertEquals(0x33, bytes[8191]);
                            }

                            @Override
                            public void onFallback(@NonNull Source from, @NonNull Source to) {
                                nested();
                            }

                            @Override
                            public void onRecovery(@NonNull Source from, @NonNull Source to) {
                                nested();
                            }
                        });
        if (scalar) {
            assertEquals(0x2222222222222222L, rng.nextLong());
            assertEquals(0x1111111111111111L, rng.nextLong());
        } else {
            byte[] data = new byte[31];
            var report = rng.generate(data);
            var expected = new byte[31];
            Arrays.fill(expected, 0, 8, (byte) 0x22);
            Arrays.fill(expected, 8, 31, (byte) 0x11);
            assertArrayEquals(expected, data);
            assertEquals(8, report.bytesFrom(Source.RDRAND));
            assertEquals(23, report.bytesFrom(Source.RDSEED));
        }
        assertEquals(2, callbacks.get());
        assertEquals(1, rng.statistics().fallbackEvents());
        assertEquals(1, rng.statistics().recoveryEvents());
    }

    @Test
    void boundedReentryIntoSameGeneratorPreservesBothWords() {
        class Listener implements RandomListener {
            SiliconRandom rng;
            long nested;

            @Override
            public void onFallback(@NonNull Source from, @NonNull Source to) {
                nested = rng.nextLong();
            }
        }
        var listener = new Listener();
        listener.rng = alternating(listener);
        assertEquals(0x2222222222222222L, listener.rng.nextLong());
        assertEquals(0x1111111111111111L, listener.nested);
        assertEquals(2, listener.rng.statistics().generationRequests());
    }
}
