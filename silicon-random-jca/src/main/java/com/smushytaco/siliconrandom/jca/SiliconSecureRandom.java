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

import com.smushytaco.siliconrandom.config.RandomConfig;

import java.io.Serial;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.security.ProviderException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.random.RandomGenerator;

/**
 * Factories for a JDK DRBG that self-seeds before accepting additional input. The selected
 * SiliconRandom source supplements the JDK at creation and on explicit reseed. An instance never
 * installs a provider globally.
 *
 * <p>If the JDK throws {@link ProviderException} during an explicit reseed or supplemental
 * input fails, further draws and seed generation throw {@link ProviderException}. Retry
 * {@link SecureRandom#reseed()} after resolving the failure or create a new generator.
 * Neither {@link #setSeed(long)} nor {@link SecureRandom#setSeed(byte[])} restores output.
 * Each Gaussian call draws fresh input through the same guard, including the first
 * call after a reseed. See {@link SiliconRandomProvider} for the difference when
 * using a generic JCA wrapper.
 */
public final class SiliconSecureRandom extends SecureRandom {
    @Serial private static final long serialVersionUID = 1L;

    private static final VarHandle WORD =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.BIG_ENDIAN);

    // SecureRandom encodes long seeds least-significant byte first.
    private static final VarHandle LONG_SEED =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

    // Keep the JDK sampling algorithms, routing each candidate through a wiped draw.
    // Calling the inherited Random.nextInt(bound) would bypass this class's nextInt().
    private final transient RandomGenerator sampler =
            new RandomGenerator() {
                @Override
                public int nextInt() {
                    return SiliconSecureRandom.this.nextInt();
                }

                @Override
                public long nextLong() {
                    return SiliconSecureRandom.this.nextLong();
                }
            };

    /**
     * Wraps a configured provider service without global registration.
     *
     * @param spi initialized DRBG service
     */
    SiliconSecureRandom(SiliconRandomProvider.Spi spi) {
        super(spi, new SiliconRandomProvider());
    }

    /**
     * Supplements the provider state with a nonzero long. The temporary eight-byte
     * representation is cleared even if the provider rejects it. As in {@link SecureRandom},
     * a zero seed is ignored. This operation cannot restore output after a failed reseed.
     *
     * @param seed supplemental seed value
     * @throws ProviderException if the provider rejects the seed
     */
    @Override
    public void setSeed(long seed) {
        // Random's constructor calls this method before the provider is initialized.
        if (seed == 0) return;
        byte[] material = new byte[Long.BYTES];
        try {
            LONG_SEED.set(material, 0, seed);
            setSeed(material);
        } finally {
            Arrays.fill(material, (byte) 0);
        }
    }

    /**
     * Reads up to four bytes in big-endian order and clears the buffer even on failure.
     *
     * @param byteCount number of bytes to request
     * @return the requested bits in the low end of an integer
     */
    private int readSmallWord(int byteCount) {
        byte[] bytes = new byte[byteCount];
        try {
            nextBytes(bytes);
            int value = 0;
            for (byte b : bytes) value = (value << Byte.SIZE) | Byte.toUnsignedInt(b);
            return value;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Uses the high bit of a single provider byte and clears the temporary buffer.
     *
     * @return a uniformly distributed boolean
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    public boolean nextBoolean() {
        return readSmallWord(1) >= 0x80;
    }

    /**
     * Draws 24 bits in one request and clears the temporary buffer.
     *
     * @return a uniform value from zero inclusive to one exclusive
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    public float nextFloat() {
        return readSmallWord(3) * 0x1.0p-24f;
    }

    /**
     * Draws all 32 bits in one request and clears the temporary buffer.
     *
     * @return a uniformly distributed integer
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    public int nextInt() {
        return readSmallWord(Integer.BYTES);
    }

    /**
     * Uses the JDK bounded sampler with {@link #nextInt()} for each candidate.
     * Each buffer is cleared before the sampler can request another candidate.
     *
     * @param bound exclusive upper bound
     * @return a uniform integer from zero inclusive to the bound exclusive
     * @throws IllegalArgumentException if the bound is not positive
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    public int nextInt(int bound) {
        return sampler.nextInt(bound);
    }

    /**
     * Draws all 64 bits in a single provider request and clears the temporary bytes.
     *
     * @return a uniformly distributed long
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    public long nextLong() {
        byte[] bytes = new byte[Long.BYTES];
        try {
            nextBytes(bytes);
            return (long) WORD.get(bytes, 0);
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }

    /**
     * Uses the JDK uniform sampler with a single call to {@link #nextLong()}.
     *
     * @return a uniform value from zero inclusive to one exclusive
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    public double nextDouble() {
        return sampler.nextDouble();
    }

    /**
     * Uses the JDK normal sampler without caching a second sample across calls.
     * Every call obtains its input through {@link #nextLong()}.
     *
     * @return a normally distributed value with mean zero and standard deviation one
     * @throws ProviderException if the provider fails or a successful reseed is required
     */
    @Override
    @SuppressWarnings("java:S3551")
    public double nextGaussian() {
        return sampler.nextGaussian();
    }

    /**
     * Returns the algorithm used by this instance.
     *
     * @return the algorithm used by this instance
     */
    @Override
    public String getAlgorithm() {
        return SiliconRandomProvider.ALGORITHM;
    }

    /**
     * Returns a generator using the default supplemental source selection.
     *
     * @return a generator using the default supplemental source selection
     */
    public static SecureRandom create() {
        return create(RandomConfig.defaults());
    }

    /**
     * Returns a self-seeded DRBG with additional input from the requested configuration.
     *
     * @param configuration supplemental source selection
     * @return a self-seeded DRBG with additional input from the requested configuration
     */
    public static SecureRandom create(RandomConfig configuration) {
        return new SiliconSecureRandom(new SiliconRandomProvider.Spi(configuration));
    }

    /**
     * Returns a DRBG requiring a hardware supplement.
     *
     * @return a DRBG requiring a hardware supplement
     */
    public static SecureRandom hardwareSeeded() {
        return create(RandomConfig.hardwareOnly());
    }

    /**
     * Returns a DRBG requiring native OS supplementation.
     *
     * @return a DRBG requiring native OS supplementation
     */
    public static SecureRandom osSeeded() {
        return create(RandomConfig.operatingSystem());
    }
}
