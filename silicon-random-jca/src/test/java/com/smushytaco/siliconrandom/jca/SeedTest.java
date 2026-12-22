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

package com.smushytaco.siliconrandom.jca;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.ProviderException;
import java.security.SecureRandom;

import static org.junit.jupiter.api.Assertions.*;

/** Observes only synthetic seed material supplied to the factory's backing provider. */
class SeedTest {
    private static final class RecordingDrbg extends SecureRandom {
        final ProviderException failure = new ProviderException("Seed rejected");
        boolean reject;
        byte[] last;
        long observed;
        int calls;

        @Override
        public void setSeed(byte[] seed) {
            calls++;
            last = seed;
            if (seed.length == Long.BYTES) {
                observed = ByteBuffer.wrap(seed).order(ByteOrder.LITTLE_ENDIAN).getLong();
            }
            if (reject) throw failure;
        }
    }

    private final RecordingDrbg drbg = new RecordingDrbg();
    private final SecureRandom rng = new SiliconSecureRandom(new SiliconRandomProvider.Spi(drbg, _ -> {}));

    /**
     * The provider sees the full value before the factory clears its temporary bytes.
     *
     * @param reject whether to fail after reading the input
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void clearsLongSeedAfterProviderCall(boolean reject) {
        drbg.reject = reject;
        for (long seed : new long[] {1L, 0x0123456789abcdefL, Long.MIN_VALUE, -1L}) {
            if (reject) {
                assertSame(drbg.failure, assertThrows(ProviderException.class, () -> rng.setSeed(seed)));
            } else {
                rng.setSeed(seed);
            }
            assertEquals(seed, drbg.observed);
            assertArrayEquals(new byte[Long.BYTES], drbg.last);
        }
    }

    /** Zero is ignored, and caller-owned arrays stay intact even on rejection. */
    @Test
    void zeroAndCallerOwnedSeedsKeepTheirExistingSemantics() {
        assertEquals(1, drbg.calls); // Startup supplement only.
        rng.setSeed(0L);
        assertEquals(1, drbg.calls);
        var bytes = new byte[] {1, 2, 3, 4, 5, 6, 7, 8};
        var original = bytes.clone();
        rng.setSeed(bytes);
        assertArrayEquals(original, bytes);
        drbg.reject = true;
        assertSame(drbg.failure, assertThrows(ProviderException.class, () -> rng.setSeed(bytes)));
        assertArrayEquals(original, bytes);
    }
}
