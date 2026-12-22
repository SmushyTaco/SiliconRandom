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
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.security.DrbgParameters;
import java.security.ProviderException;
import java.security.SecureRandom;
import java.security.SecureRandomParameters;
import java.util.Arrays;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the provider through SecureRandom with a controllable supplemental source. */
class ReseedTest {
    private static final class Generator extends SecureRandom {
        Generator(SecureRandom drbg, Consumer<byte[]> supplement) {
            super(new SiliconRandomProvider.Spi(drbg, supplement), new SiliconRandomProvider());
        }
    }

    private static final class Supplement implements Consumer<byte[]> {
        final ProviderException failure = new ProviderException("Supplement unavailable");
        boolean fail;
        byte[] last;

        @Override
        public void accept(byte[] material) {
            last = material;
            Arrays.fill(material, (byte) 37);
            if (fail) throw failure;
        }
    }

    private static void assertBlocked(SecureRandom rng) {
        var bytes = new byte[16];
        Arrays.fill(bytes, (byte) 42);
        var original = bytes.clone();
        assertThrows(ProviderException.class, () -> rng.nextBytes(bytes));
        var parameters = DrbgParameters.nextBytes(-1, false, null);
        assertThrows(ProviderException.class, () -> rng.nextBytes(bytes, parameters));
        assertArrayEquals(original, bytes);
        assertThrows(ProviderException.class, () -> rng.generateSeed(16));
        assertThrows(ProviderException.class, rng::nextLong);
        assertThrows(ProviderException.class, rng::nextBoolean);
        assertThrows(ProviderException.class, rng::nextFloat);
        assertThrows(ProviderException.class, () -> rng.nextFloat(3.0f));
        assertThrows(ProviderException.class, rng::nextInt);
        assertThrows(ProviderException.class, () -> rng.nextInt(33));
        assertThrows(ProviderException.class, () -> rng.nextInt(5, 37));
    }

    @Test
    void sharedGeneratorRequiresCompleteReseedAfterSupplementFailure() throws Exception {
        var input = new Supplement();
        var rng = new Generator(SecureRandom.getInstance("DRBG", "SUN"), input);
        rng.nextLong();
        assertArrayEquals(new byte[32], input.last);
        input.fail = true;
        assertSame(input.failure, assertThrows(ProviderException.class, rng::reseed));
        assertArrayEquals(new byte[32], input.last);
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> assertBlocked(rng)).get(5, TimeUnit.SECONDS);
            rng.setSeed(new byte[32]);
            assertBlocked(rng);
            var parameters = DrbgParameters.reseed(false, null);
            assertSame(input.failure, assertThrows(ProviderException.class, () -> rng.reseed(parameters)));
            assertBlocked(rng);
            input.fail = false;
            rng.reseed(parameters);
            assertArrayEquals(new byte[32], input.last);
            worker.submit(() -> {
                rng.nextLong();
                rng.nextBytes(new byte[8], DrbgParameters.nextBytes(-1, false, null));
                assertEquals(16, rng.generateSeed(16).length);
            }).get(5, TimeUnit.SECONDS);
        }
    }

    /** Even a successful reseed must separate the old Gaussian sequence from the new one. */
    @Test
    void factoryGaussianRequestsNewInputAfterSuccessfulReseed() {
        var drbg = new SecureRandom() {
            boolean rejectReads;

            @Override
            public void reseed() {}

            @Override
            public void nextBytes(byte[] bytes) {
                if (rejectReads) throw new ProviderException("Read after reseed");
                super.nextBytes(bytes);
            }
        };
        var rng = new SiliconSecureRandom(new SiliconRandomProvider.Spi(drbg, new Supplement()));
        assertTrue(Double.isFinite(rng.nextGaussian()));
        rng.reseed();
        drbg.rejectReads = true;
        assertThrows(ProviderException.class, rng::nextGaussian);
    }

    /** A sample drawn before a failed reseed must never satisfy a later factory call. */
    @Test
    void factoryGaussianCannotBypassReseedFailureAcrossThreads() throws Exception {
        var input = new Supplement();
        var spi = new SiliconRandomProvider.Spi(SecureRandom.getInstance("DRBG", "SUN"), input);
        SecureRandom rng = new SiliconSecureRandom(spi);
        assertTrue(Double.isFinite(rng.nextGaussian()));
        input.fail = true;
        assertSame(input.failure, assertThrows(ProviderException.class, rng::reseed));
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> {
                assertThrows(ProviderException.class, rng::nextGaussian);
                assertThrows(ProviderException.class, () -> rng.nextGaussian(3, 2));
                assertThrows(ProviderException.class, rng::nextDouble);
                assertBlocked(rng);
            }).get(5, TimeUnit.SECONDS);
            input.fail = false;
            rng.reseed();
            worker.submit(() -> {
                assertTrue(Double.isFinite(rng.nextGaussian()));
                assertTrue(Double.isFinite(rng.nextGaussian(3, 2)));
                assertTrue(Double.isFinite(rng.nextDouble()));
            }).get(5, TimeUnit.SECONDS);
        }
    }

    /**
     * Exercises failure before the supplemental source is reached, then a failed and a
     * successful retry. Parameter validation and caller seeding must preserve readiness.
     *
     * @param parameterized whether the initial failure uses explicit reseed parameters
     * @throws Exception if the cross-thread check fails
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void providerFailureRequiresCompleteReseed(boolean parameterized) throws Exception {
        var failure = new ProviderException("Provider reseed failed");
        var drbg = new SecureRandom() {
            boolean fail = true;
            boolean supported = true;

            @Override
            public void reseed() {
                if (!supported) throw new UnsupportedOperationException();
                if (fail) throw failure;
            }

            @Override
            public void reseed(SecureRandomParameters params) {
                if (!(params instanceof DrbgParameters.Reseed)) throw new IllegalArgumentException();
                reseed();
            }
        };
        var input = new Supplement();
        var rng = new SiliconSecureRandom(new SiliconRandomProvider.Spi(drbg, input));
        var initial = input.last;
        var invalid = new SecureRandomParameters() {};
        var valid = DrbgParameters.reseed(false, null);
        drbg.supported = false;
        assertThrows(UnsupportedOperationException.class, rng::reseed);
        drbg.supported = true;
        assertThrows(IllegalArgumentException.class, () -> rng.reseed(invalid));
        rng.nextLong();
        Executable reseed = parameterized ? () -> rng.reseed(valid) : rng::reseed;
        var thrown = assertThrows(ProviderException.class, reseed);
        assertSame(failure, thrown);
        assertSame(initial, input.last);
        try (var worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> {
                assertBlocked(rng);
                assertThrows(ProviderException.class, rng::nextDouble);
                assertThrows(ProviderException.class, rng::nextGaussian);
            }).get(5, TimeUnit.SECONDS);
            rng.setSeed(123L);
            assertBlocked(rng);
            rng.setSeed(new byte[32]);
            assertThrows(IllegalArgumentException.class, () -> rng.reseed(invalid));
            drbg.supported = false;
            assertThrows(UnsupportedOperationException.class, () -> rng.reseed(valid));
            assertBlocked(rng);

            drbg.supported = true;
            drbg.fail = false;
            input.fail = true;
            assertSame(input.failure, assertThrows(ProviderException.class, rng::reseed));
            assertBlocked(rng);
            input.fail = false;
            rng.reseed(valid);
            assertNotSame(initial, input.last);
            worker.submit(() -> {
                rng.nextLong();
                assertEquals(8, rng.generateSeed(8).length);
            }).get(5, TimeUnit.SECONDS);
        }
    }

    @Test
    void rejectedReseedParametersDoNotChangeReadiness() throws Exception {
        var input = new Supplement();
        var rng = new Generator(SecureRandom.getInstance("DRBG", "SUN"), input);
        var invalid = new SecureRandomParameters() {};
        assertThrows(IllegalArgumentException.class, () -> rng.reseed(invalid));
        rng.nextLong();
        input.fail = true;
        assertThrows(ProviderException.class, rng::reseed);
        assertThrows(IllegalArgumentException.class, () -> rng.reseed(invalid));
        assertBlocked(rng);
    }

    @Test
    void failedApplicationOfSupplementAlsoBlocksOutput() {
        var input = new Supplement();
        var drbg = new SecureRandom() {
            boolean reject;

            @Override
            public void reseed() {}

            @Override
            public void setSeed(byte[] seed) {
                if (reject) throw new ProviderException("Supplement rejected");
            }
        };
        var rng = new Generator(drbg, input);
        drbg.reject = true;
        assertThrows(ProviderException.class, rng::reseed);
        assertArrayEquals(new byte[32], input.last);
        assertBlocked(rng);
        drbg.reject = false;
        rng.reseed();
        rng.nextLong();
    }

    @Test
    void failedStartupWipesMaterialAndDoesNotReturnAGenerator() throws Exception {
        var input = new Supplement();
        input.fail = true;
        var drbg = SecureRandom.getInstance("DRBG", "SUN");
        assertSame(input.failure, assertThrows(ProviderException.class, () -> new Generator(drbg, input)));
        assertArrayEquals(new byte[32], input.last);
    }
}
