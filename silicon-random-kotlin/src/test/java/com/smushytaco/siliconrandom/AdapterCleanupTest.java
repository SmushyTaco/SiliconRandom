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

package com.smushytaco.siliconrandom;

import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.internal.AdapterReaders;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.kotlin.ExtensionsKt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.SecureRandom;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** Observes the adapter's actual destination using synthetic data and a failing provider. */
class AdapterCleanupTest {
    private static final class FailingProvider extends SecureRandom {
        private byte[] destination = new byte[0];

        @Override
        public void nextBytes(byte[] bytes) {
            destination = bytes;
            Arrays.fill(bytes, 0, bytes.length / 2, (byte) 1);
            throw new IllegalStateException("Synthetic partial write");
        }
    }

    /** A partial double draw propagates the failure and clears the core scratch word. */
    @Test
    void failedDoubleClearsItsWord() {
        var provider = new FailingProvider();
        var generator = SiliconRandom.select(
                SiliconRandom.builder().sources(Source.JDK).startupCheck(StartupCheck.NONE)
                        .statistics(true).configuration(),
                Engine.QUIET, ignored -> AdapterReaders.from(provider));
        var adapter = ExtensionsKt.asKotlinRandom(generator);

        assertThrows(RandomGenerationException.class, () -> adapter.nextDouble(-1.0, 1.0));
        assertArrayEquals(new byte[Long.BYTES], provider.destination);
        assertEquals(1, generator.statistics().failedRequests());
        assertEquals(0, generator.statistics().bytesGenerated());
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 32, 8193})
    void onlyAdapterOwnedArraysAreClearedOnFailure(int size) {
        var provider = new FailingProvider();
        var generator = SiliconRandom.select(
                SiliconRandom.builder().sources(Source.JDK).startupCheck(StartupCheck.NONE).configuration(),
                Engine.QUIET, ignored -> AdapterReaders.from(provider));
        var adapter = ExtensionsKt.asKotlinRandom(generator);

        assertThrows(RandomGenerationException.class, () -> adapter.nextBytes(size));
        assertArrayEquals(new byte[size], provider.destination);

        var caller = new byte[size];
        Arrays.fill(caller, (byte) 7);
        assertThrows(RandomGenerationException.class, () -> adapter.nextBytes(caller));
        assertSame(caller, provider.destination);
        assertEquals(1, caller[0]);
        assertEquals(7, caller[size - 1]);
    }
}
