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

import java.nio.ByteBuffer;
import java.security.ProviderException;
import java.security.SecureRandom;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies factory request sizes, conversion boundaries and temporary buffer cleanup. */
class ScalarTest {
    /** Supplies a known bit pattern and retains the last destination to check cleanup. */
    private static final class RecordingDrbg extends SecureRandom {
        private long word;
        private int requests;
        private byte[] last;
        private boolean fail;

        @Override
        public void nextBytes(byte[] bytes) {
            requests++;
            last = bytes;
            Arrays.fill(bytes, (byte) 0x5a);
            if (fail) throw new ProviderException("Simulated failure after writing");
            if (bytes.length <= Long.BYTES) {
                ByteBuffer.allocate(Long.BYTES).putLong(word).position(Long.BYTES - bytes.length)
                        .get(bytes);
            }
        }

        /**
         * Verifies that one request was made and that its temporary storage was cleared.
         *
         * @param size expected request length in bytes
         */
        void checkDraw(int size) {
            assertEquals(1, requests);
            assertArrayEquals(new byte[size], last);
            requests = 0;
        }
    }

    private final RecordingDrbg drbg = new RecordingDrbg();
    private final SecureRandom random =
            new SiliconSecureRandom(new SiliconRandomProvider.Spi(drbg, _ -> {}));

    /** Excludes the initial self-seeding request from the scalar counts. */
    ScalarTest() {
        drbg.requests = 0;
    }

    /** Both halves of the provider word contribute, including their sign bits. */
    @Test
    void longUsesOneCompleteWord() {
        drbg.word = 0x89abcdef_fedcba98L;
        assertEquals(drbg.word, random.nextLong());
        drbg.checkDraw(Long.BYTES);
    }

    /** The minimum is attainable and the largest input stays below one. */
    @Test
    void doubleUsesOneWordAndKeepsTheUpperBoundExclusive() {
        drbg.word = 0;
        assertEquals(0.0, random.nextDouble());
        drbg.checkDraw(Long.BYTES);
        drbg.word = -1;
        assertEquals(Math.nextDown(1.0), random.nextDouble());
        drbg.checkDraw(Long.BYTES);
    }

    /** The top bit determines the boolean and the full 24 bits determine the fraction. */
    @Test
    void smallScalarsUseTheExpectedBitsAndClearTheirBuffers() {
        drbg.word = 0x7f;
        assertFalse(random.nextBoolean());
        drbg.checkDraw(1);
        drbg.word = 0x80;
        assertTrue(random.nextBoolean());
        drbg.checkDraw(1);

        drbg.word = 0;
        assertEquals(0.0f, random.nextFloat());
        drbg.checkDraw(3);
        drbg.word = 0xffffff;
        assertEquals(Math.nextDown(1.0f), random.nextFloat());
        drbg.checkDraw(3);
        drbg.word = 0x800000;
        assertEquals(1.5f, random.nextFloat(3.0f));
        drbg.checkDraw(3);

        drbg.word = 0x89abcdefL;
        assertEquals(0x89abcdef, random.nextInt());
        drbg.checkDraw(Integer.BYTES);
    }

    /** Invalid bounds consume no input. Valid power-of-two ranges need one draw. */
    @Test
    void boundedIntegersPreserveBoundsAndClearScratch() {
        assertThrows(IllegalArgumentException.class, () -> random.nextInt(0));
        assertThrows(IllegalArgumentException.class, () -> random.nextInt(-1));
        assertThrows(IllegalArgumentException.class, () -> random.nextInt(7, 7));
        assertEquals(0, drbg.requests);
        drbg.word = -1;
        assertEquals(31, random.nextInt(32));
        drbg.checkDraw(Integer.BYTES);
        assertEquals(36, random.nextInt(5, 37));
        drbg.checkDraw(Integer.BYTES);
    }

    /** The first word forces rejection, and both scratch arrays must be cleared. */
    @Test
    @SuppressWarnings("ConstantValue")
    void boundedIntegerClearsRejectedWordBeforeRetry() {
        var rejectingDrbg = new SecureRandom() {
            int attempts;
            byte[] previous;

            @Override
            public void nextBytes(byte[] bytes) {
                if (bytes.length == 32) return; // Initial self-seeding.
                assertEquals(Integer.BYTES, bytes.length);
                if (previous != null) assertArrayEquals(new byte[Integer.BYTES], previous);
                assertTrue(++attempts <= 2);
                Arrays.fill(bytes, attempts == 1 ? (byte) -1 : (byte) 1);
                previous = bytes;
            }
        };
        var rng = new SiliconSecureRandom(new SiliconRandomProvider.Spi(rejectingDrbg, _ -> {}));
        int value = rng.nextInt((1 << 30) + 1);
        assertTrue(value >= 0 && value <= (1 << 30));
        assertEquals(2, rejectingDrbg.attempts);
        assertArrayEquals(new byte[Integer.BYTES], rejectingDrbg.previous);
    }

    /** All smaller scalar paths clear partially generated input before propagating a failure. */
    @Test
    void failedSmallReadsWipeScratch() {
        drbg.fail = true;
        assertThrows(ProviderException.class, random::nextBoolean);
        drbg.checkDraw(1);
        assertThrows(ProviderException.class, random::nextFloat);
        drbg.checkDraw(3);
        assertThrows(ProviderException.class, () -> random.nextFloat(3.0f));
        drbg.checkDraw(3);
        assertThrows(ProviderException.class, random::nextInt);
        drbg.checkDraw(Integer.BYTES);
        assertThrows(ProviderException.class, () -> random.nextInt(33));
        drbg.checkDraw(Integer.BYTES);
        assertThrows(ProviderException.class, () -> random.nextInt(5, 37));
        drbg.checkDraw(Integer.BYTES);
    }

    /** Each scalar path clears the scratch word even when the provider throws. */
    @Test
    void failedScalarReadsWipeScratch() {
        drbg.fail = true;
        assertThrows(ProviderException.class, random::nextLong);
        drbg.checkDraw(Long.BYTES);
        assertThrows(ProviderException.class, random::nextDouble);
        drbg.checkDraw(Long.BYTES);
        assertThrows(ProviderException.class, random::nextGaussian);
        drbg.checkDraw(Long.BYTES);
    }
}
