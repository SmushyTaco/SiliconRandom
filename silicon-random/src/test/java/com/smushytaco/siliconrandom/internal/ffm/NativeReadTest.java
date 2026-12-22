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

package com.smushytaco.siliconrandom.internal.ffm;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.NativeRandomException;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.platform.OperatingSystem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.foreign.MemorySegment;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class NativeReadTest {
    @ParameterizedTest
    @EnumSource(
            value = OperatingSystem.class,
            names = {"LINUX", "FREEBSD"})
    void retriesInterruptedCallsWithoutDiscardingProgress(OperatingSystem os) {
        var attempts = new AtomicInteger();
        var reader =
                UnixRandom.reader(
                        os,
                        (out, n) -> {
                            switch (attempts.incrementAndGet()) {
                                case 1, 3 -> {
                                    return -4;
                                }
                                case 2 -> {
                                    out.asSlice(0, 3).fill((byte) 1);
                                    return 3;
                                }
                                default -> {
                                    assertEquals(5, n);
                                    out.fill((byte) 2);
                                    return n;
                                }
                            }
                        });
        var data = new byte[8];
        assertEquals(8, Engine.read(Source.OS, reader, MemorySegment.ofArray(data), 8));
        assertArrayEquals(new byte[] {1, 1, 1, 2, 2, 2, 2, 2}, data);
        assertEquals(4, attempts.get());
    }

    @Test
    void interruptedCallsAreBoundedAndOtherErrorsPreserveTheirCode() {
        var out = MemorySegment.ofArray(new byte[64]);
        for (int code : new int[] {4, 22, 123}) {
            var calls = new AtomicInteger();
            var reader =
                    UnixRandom.reader(
                            OperatingSystem.LINUX,
                            (_, _) -> {
                                calls.incrementAndGet();
                                return -code;
                            });
            var failure =
                    assertThrows(
                            NativeRandomException.class,
                            () -> Engine.read(Source.OS, reader, out, 64));
            assertEquals(code, failure.errorCode());
            assertEquals("getrandom", failure.operation());
            assertEquals(Source.OS, failure.source());
            assertEquals(code == 4 ? 257 : 1, calls.get());
        }
        for (int count : new int[] {0, 65}) {
            var reader = UnixRandom.reader(OperatingSystem.FREEBSD, (_, _) -> count);
            assertThrows(
                    RandomGenerationException.class, () -> Engine.read(Source.OS, reader, out, 64));
        }
    }
}
