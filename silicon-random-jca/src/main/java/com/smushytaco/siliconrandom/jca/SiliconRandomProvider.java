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

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.config.RandomConfig;
import org.jspecify.annotations.Nullable;

import java.io.*;
import java.security.*;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Optional SiliconDRBG provider. Uses an explicitly selected JDK provider to avoid recursive
 * provider lookup. No FIPS validation is claimed.
 *
 * <p>If the JDK throws {@link ProviderException} during an explicit reseed or the configured
 * supplement fails, both {@link SecureRandom#nextBytes(byte[])} overloads and
 * {@link SecureRandom#generateSeed(int)} throw {@link ProviderException} until a complete
 * reseed succeeds. Invalid parameters and unsupported reseed operations leave the previous
 * state unchanged. Caller-provided seed material cannot restore output.
 *
 * <p>The generic wrapper returned by {@link SecureRandom#getInstance(String, Provider)}
 * can return a cached {@link SecureRandom#nextGaussian()} sample without calling this
 * provider. For strict recovery, discard that wrapper after a failed reseed or use
 * {@link SiliconSecureRandom#create()}, which never caches Gaussian samples.
 */
public final class SiliconRandomProvider extends Provider {
    @Serial private static final long serialVersionUID = 1L;

    /** Registered provider name. */
    public static final String NAME = "SiliconRandom";

    /** SecureRandom algorithm identifier. */
    public static final String ALGORITHM = "SiliconDRBG";

    /** Constructs a provider without changing the global provider order. */
    public SiliconRandomProvider() {
        super(NAME, "2.0.0", "JDK DRBG with supplemental SiliconRandom input");
        putService(
                new Service(
                        this, "SecureRandom", ALGORITHM, Spi.class.getName(), List.of(), Map.of()) {
                    @Override
                    public Object newInstance(@Nullable Object parameter)
                            throws NoSuchAlgorithmException {
                        if (parameter != null)
                            throw new NoSuchAlgorithmException(
                                    "No constructor parameters supported");
                        return new Spi(RandomConfig.defaults());
                    }
                });
    }

    static final class Spi extends SecureRandomSpi {
        @Serial private static final long serialVersionUID = 1L;
        private final transient SecureRandom drbg;
        private final transient Consumer<byte[]> supplement;
        // SecureRandom serializes calls to this service (no ThreadSafe attribute).
        private transient boolean reseedRequired;

        Spi(RandomConfig config) {
            this(openDrbg(), SiliconRandom.create(config)::nextBytes);
        }

        private static SecureRandom openDrbg() {
            try {
                return SecureRandom.getInstance("DRBG", "SUN");
            } catch (GeneralSecurityException e) {
                throw new ProviderException("SUN DRBG required", e);
            }
        }

        /** Initializes the DRBG before requesting any supplemental input. */
        Spi(SecureRandom drbg, Consumer<byte[]> supplement) {
            this.drbg = drbg;
            this.supplement = supplement;
            // The provider must obtain its own seed before any caller-supplied input.
            byte[] initial = new byte[32];
            try {
                drbg.nextBytes(initial);
            } finally {
                Arrays.fill(initial, (byte) 0);
            }
            supplement();
        }

        private void supplement() {
            byte[] material = new byte[32];
            try {
                supplement.accept(material);
                drbg.setSeed(material);
            } finally {
                Arrays.fill(material, (byte) 0);
            }
        }

        private void requireReady() {
            if (reseedRequired)
                throw new ProviderException("A successful reseed is required before generating output");
        }

        @Override
        protected void engineSetSeed(byte[] seed) {
            drbg.setSeed(seed);
        }

        @Override
        protected byte[] engineGenerateSeed(int numBytes) {
            requireReady();
            return drbg.generateSeed(numBytes);
        }

        @Override
        protected void engineNextBytes(byte[] bytes) {
            requireReady();
            drbg.nextBytes(bytes);
        }

        @Override
        protected void engineNextBytes(byte[] bytes, SecureRandomParameters parameters) {
            requireReady();
            drbg.nextBytes(bytes, parameters);
        }

        @Override
        protected @Nullable SecureRandomParameters engineGetParameters() {
            return drbg.getParameters();
        }

        @Override
        protected void engineReseed(@Nullable SecureRandomParameters parameters) {
            // Invalid parameters and unsupported operations leave the prior state intact.
            try {
                if (parameters == null) drbg.reseed();
                else drbg.reseed(parameters);
            } catch (ProviderException failure) {
                reseedRequired = true;
                throw failure;
            }
            // Only successful collection and application of the supplement restore output.
            reseedRequired = true;
            supplement();
            reseedRequired = false;
        }

        @Serial
        private void writeObject(ObjectOutputStream out) throws IOException {
            throw new NotSerializableException("Random generator state must not be copied");
        }

        @Serial
        private void readObject(ObjectInputStream in) throws IOException {
            throw new InvalidObjectException("Generator state cannot be restored");
        }
    }
}
