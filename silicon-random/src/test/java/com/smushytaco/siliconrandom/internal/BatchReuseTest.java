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
import com.smushytaco.siliconrandom.listener.RandomListener;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Checks worker reuse without relying on hardware availability or garbage collection timing. */
class BatchReuseTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void nestedRequestsAndVirtualThreadsHaveIndependentState(boolean virtual) throws Exception {
        try (var executor = Executors.newSingleThreadExecutor(
                virtual ? Thread.ofVirtual().factory() : Thread.ofPlatform().factory())) {
            executor.submit(() -> {
                var first = HardwarePair.Batch.borrow();
                try (first) {
                    first.recheckPrimary = true;
                    try (var nested = HardwarePair.Batch.borrow()) {
                        assertNotSame(first, nested);
                        assertFalse(nested.recheckPrimary);
                    }
                    assertTrue(first.recheckPrimary);
                }
                try (var next = HardwarePair.Batch.borrow()) {
                    if (virtual) assertNotSame(first, next);
                    else assertSame(first, next);
                    assertFalse(next.recheckPrimary);
                }
            }).get();
        }
    }

    private static SiliconRandom paired(RandomListener listener, Reader primary) {
        var config = SiliconRandom.builder().sources(Source.RDSEED, Source.RDRAND)
                .dynamicFallback(true).startupCheck(StartupCheck.NONE).configuration();
        Reader alternate = (out, size) -> {
            out.asSlice(0, size).fill((byte) 2);
            return size;
        };
        return TestSources.select(config, listener, s -> s == Source.RDSEED ? primary : alternate);
    }

    @Test
    void nestedRecoveryCannotEraseTheOuterFallbackNotification() {
        var nested = paired(Engine.QUIET, (out, size) -> {
            out.asSlice(0, size).fill((byte) 3);
            return size;
        });
        var switches = new AtomicInteger();
        var listener = new RandomListener() {
            @Override
            public void onRecovery(@NonNull Source from, @NonNull Source to) {
                assertEquals(0x0303030303030303L, nested.nextLong());
            }

            @Override
            public void onFallback(@NonNull Source from, @NonNull Source to) {
                switches.incrementAndGet();
            }
        };
        var calls = new AtomicInteger();
        var outer = paired(listener, (out, _) -> {
            if (calls.incrementAndGet() == 1) return 0;
            out.asSlice(0, 8).fill((byte) 1);
            return 8;
        });
        assertEquals(Set.of(Source.RDRAND), outer.nextBytesWithSources(new byte[8]));
        var mixed = new byte[16];
        assertEquals(Set.of(Source.RDSEED, Source.RDRAND), outer.nextBytesWithSources(mixed));
        for (int i = 0; i < mixed.length; i++) assertEquals(i < 8 ? 1 : 2, mixed[i]);
        assertEquals(2, switches.get());
    }

    @Test
    void throwingListenerReleasesThePlatformSlot() {
        var first = HardwarePair.Batch.borrow();
        first.close();
        var failure = new IllegalStateException("Callback failed");
        var rng = paired(new RandomListener() {
            @Override
            public void onFallback(@NonNull Source from, @NonNull Source to) {
                try (var nested = HardwarePair.Batch.borrow()) {
                    assertNotSame(first, nested);
                }
                throw failure;
            }
        }, (_, _) -> 0);
        assertSame(failure, assertThrows(IllegalStateException.class, () -> rng.nextBytes(new byte[8])));
        try (var next = HardwarePair.Batch.borrow()) {
            assertSame(first, next);
            assertFalse(next.recheckPrimary);
        }
    }
}
