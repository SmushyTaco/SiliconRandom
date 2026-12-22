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
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.report.HealthStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the native probe buffer without depending on a particular CPU instruction. */
class NativeProbeTest {
    private static SiliconRandom generator(Reader reader) {
        var policy = SiliconRandom.builder().sources(Source.OS)
                .startupCheck(StartupCheck.NONE).statistics(true).configuration();
        return TestSources.select(policy, Engine.QUIET, ignored -> reader);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void everyProbeExitClearsOrReleasesItsWord(boolean virtual) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor(
                virtual ? Thread.ofVirtual().factory() : Thread.ofPlatform().factory())) {
            executor.submit(() -> {
                for (int failure = 0; failure <= 16; failure++) checkExit(virtual, failure);
            }).get();
        }
    }

    private static void checkExit(boolean virtual, int failure) {
        var calls = new AtomicInteger();
        var seen = new AtomicReference<MemorySegment>();
        var rng = generator((out, n) -> {
            assertTrue(out.isNative());
            assertEquals(Long.BYTES, n);
            if (seen.get() == null) seen.set(out);
            assertSame(seen.get(), out);
            out.fill((byte) 1);
            if (calls.incrementAndGet() == failure) throw new IllegalStateException("Partial write");
            return n;
        });
        var before = rng.statistics();
        var result = rng.probe();
        assertEquals(failure == 0 ? HealthStatus.HEALTHY : HealthStatus.FAILED, result.status());
        assertEquals(failure == 0 ? 16 : failure - 1, result.successfulReads());
        assertEquals(before, rng.statistics());
        assertTrue(rng.sourcesUsed().isEmpty());
        if (virtual) {
            assertFalse(seen.get().scope().isAlive());
        } else {
            assertEquals(0L, seen.get().get(ValueLayout.JAVA_LONG, 0));
            // The same reader asserts identity when a scalar call borrows the restored slot.
            assertEquals(0x0101010101010101L, rng.nextLong());
            assertEquals(0L, seen.get().get(ValueLayout.JAVA_LONG, 0));
        }
    }

    @Test
    void nestedProbeAndScalarCallsLeaveTheOuterWordIntact() {
        var active = new AtomicReference<MemorySegment>();
        var inner = generator((out, n) -> {
            assertNotEquals(active.get().address(), out.address());
            out.fill((byte) 2);
            return n;
        });
        var outer = generator((out, n) -> {
            active.set(out);
            out.fill((byte) 1);
            assertEquals(16, inner.probe().successfulReads());
            assertEquals(0x0202020202020202L, inner.nextLong());
            assertEquals(0x0101010101010101L, out.get(ValueLayout.JAVA_LONG, 0));
            return n;
        });
        assertEquals(16, outer.probe().successfulReads());
        assertEquals(0x0101010101010101L, outer.nextLong());
    }
}
