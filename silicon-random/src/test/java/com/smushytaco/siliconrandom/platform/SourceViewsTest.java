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

package com.smushytaco.siliconrandom.platform;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.internal.Engine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Internal reuse checks do not make collection identity part of the public contract. */
class SourceViewsTest {
    @Test
    void repeatedQueriesReuseCompleteReadOnlySnapshots() {
        var caps = SiliconRandom.capabilities();
        var hardware = caps.hardwareSources();
        var available = caps.availableSources();
        var info = caps.sources();
        assertEquals(EnumSet.allOf(Source.class), info.keySet());
        for (var source : Source.values()) {
            assertEquals(caps.info(source), info.get(source));
            assertEquals(caps.available(source), available.contains(source));
            assertEquals(source.isHardware() && caps.available(source), hardware.contains(source));
        }
        assertThrows(UnsupportedOperationException.class, hardware::clear);
        assertThrows(UnsupportedOperationException.class, available::clear);
        assertThrows(UnsupportedOperationException.class, info::clear);
        var entry = info.entrySet().iterator().next();
        var value = entry.getValue();
        assertThrows(UnsupportedOperationException.class, () -> entry.setValue(value));
        assertSame(hardware, caps.hardwareSources());
        assertSame(available, caps.availableSources());
        assertSame(info, caps.sources());
    }

    @ParameterizedTest
    @EnumSource(Source.class)
    void singletonLabelsAreReusedWithoutReusingOutput(Source source) {
        var reads = new AtomicInteger();
        var rng = TestSources.select(
                SiliconRandom.builder().sources(source).startupCheck(StartupCheck.NONE).configuration(),
                Engine.QUIET,
                ignored -> (out, size) -> {
                    out.asSlice(0, size).fill((byte) reads.incrementAndGet());
                    return size;
                });
        var empty = rng.sourcesUsed();
        var bytes = new byte[8];
        var first = rng.nextBytesWithSources(bytes);
        assertEquals(Set.of(source), first);
        assertEquals(1, bytes[0]);
        assertSame(first, rng.nextBytesWithSources(bytes));
        assertEquals(2, bytes[0]);
        assertTrue(empty.isEmpty());
        assertTrue(rng.nextBytesWithSources(new byte[0]).isEmpty());
        assertSame(first, rng.sourcesUsed());
        assertThrows(UnsupportedOperationException.class, first::clear);
    }

    @ParameterizedTest
    @CsvSource({"RDSEED,RDRAND", "RNDRRS,RNDR"})
    void contributorsTrackIndividualFillsAcrossStallAndRecovery(Source preferred, Source fallback) {
        var calls = new AtomicInteger();
        var rng = TestSources.select(
                SiliconRandom.builder().sources(preferred, fallback).dynamicFallback(true)
                        .startupCheck(StartupCheck.NONE).configuration(),
                Engine.QUIET,
                source -> (out, size) -> {
                    int count = size;
                    if (source == preferred) {
                        count = switch (calls.incrementAndGet()) {
                            case 2 -> 0;
                            case 3 -> Long.BYTES;
                            default -> size;
                        };
                    }
                    out.asSlice(0, count).fill((byte) 1);
                    return count;
                });
        var primary = rng.nextBytesWithSources(new byte[8]);
        assertSame(primary, rng.sourcesUsed());
        var alternate = rng.nextBytesWithSources(new byte[8]);
        var both = rng.nextBytesWithSources(new byte[16]);
        assertSame(primary, rng.nextBytesWithSources(new byte[8]));
        assertEquals(Set.of(preferred), primary);
        assertEquals(Set.of(fallback), alternate);
        assertEquals(Set.of(preferred, fallback), both);
        assertSame(both, rng.sourcesUsed());
        assertThrows(UnsupportedOperationException.class, both::clear);
    }
}
