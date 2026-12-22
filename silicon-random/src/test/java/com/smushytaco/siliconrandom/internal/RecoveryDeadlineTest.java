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

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import org.junit.jupiter.api.Test;

import java.lang.foreign.MemorySegment;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Verifies the exact instant at which a recovery window expires. */
class RecoveryDeadlineTest {
    @Test
    void retriesPrimaryAtDeadline() {
        var policy =
                RecoveryPolicy.builder()
                        .initialBytes(24)
                        .maximumBytes(40)
                        .maximumDelay(Duration.ofMillis(2))
                        .build();
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var ready = new AtomicInteger();
        var pair =
                new HardwarePair(
                        Source.RDSEED,
                        (_, n) -> ready.getAndIncrement() == 0 ? 0 : n,
                        Source.RDRAND,
                        (_, n) -> n,
                        Source.RDSEED,
                        clock::get,
                        policy);
        var out = MemorySegment.ofArray(new byte[8]);
        assertTrue(pair.read(out, 8, new HardwarePair.Batch()).switched);
        clock.set(1_999_999);
        assertEquals(8, pair.read(out, 8, new HardwarePair.Batch()).fallbackBytes);
        clock.incrementAndGet();
        assertTrue(pair.read(out, 8, new HardwarePair.Batch()).recovered);
    }
}
