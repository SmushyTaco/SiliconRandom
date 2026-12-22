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

import com.smushytaco.siliconrandom.Hardware;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.config.RandomConfig;
import org.junit.jupiter.api.Test;

import java.security.DrbgParameters;
import java.security.SecureRandom;
import java.security.SecureRandomParameters;
import java.security.Security;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class ProviderTest {
    @Test
    void nullabilityContracts() throws Exception {
        assertTrue(
                SiliconRandomProvider.class
                        .getPackage()
                        .isAnnotationPresent(org.jspecify.annotations.NullMarked.class));
        var spi = SiliconRandomProvider.Spi.class;
        var nullable = org.jspecify.annotations.Nullable.class;
        assertTrue(
                spi.getDeclaredMethod("engineGetParameters")
                        .getAnnotatedReturnType()
                        .isAnnotationPresent(nullable));
        assertTrue(
                spi.getDeclaredMethod("engineReseed", SecureRandomParameters.class)
                        .getAnnotatedParameterTypes()[0]
                        .isAnnotationPresent(nullable));
    }

    @Test
    void byProviderInstance() throws Exception {
        SecureRandom rng = SecureRandom.getInstance("SiliconDRBG", new SiliconRandomProvider());
        assertEquals("SiliconRandom", rng.getProvider().getName());
        assertEquals(32, rng.generateSeed(32).length);
        assertNotNull(rng.getParameters());
        rng.setSeed(new byte[32]);
        rng.reseed();
        byte[] a = new byte[32], b = new byte[32];
        rng.nextBytes(a);
        rng.nextBytes(b, DrbgParameters.nextBytes(-1, false, new byte[] {1}));
        assertFalse(Arrays.equals(a, b));
    }

    @Test
    void explicitSources() {
        assertEquals("SiliconDRBG", SiliconSecureRandom.create().getAlgorithm());
        SiliconSecureRandom.create(RandomConfig.defaults()).nextLong();
        SiliconSecureRandom.osSeeded().nextLong();
        if (!Hardware.capabilities().hardwareSources().isEmpty())
            SiliconSecureRandom.hardwareSeeded().nextLong();
    }

    @Test
    void providerInstalledFirstDoesNotRecurse() throws Exception {
        var provider = new SiliconRandomProvider();
        if (Security.insertProviderAt(provider, 1) == -1) fail("Unexpected registered provider");
        try {
            SecureRandom.getInstance("SiliconDRBG", "SiliconRandom").nextLong();
            SiliconRandom.jdk().nextLong();
        } finally {
            Security.removeProvider(provider.getName());
        }
    }
}
