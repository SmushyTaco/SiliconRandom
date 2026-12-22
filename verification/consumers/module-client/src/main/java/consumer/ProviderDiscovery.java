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

package consumer;

import java.security.Provider;
import java.security.SecureRandom;
import java.util.ServiceLoader;

/** Checks the JCA service declaration without directly constructing or registering a provider. */
final class ProviderDiscovery {
    private ProviderDiscovery() {}

    /** Finds SiliconRandom among the boot layer's providers and requests a draw through JCA. */
    static void main() throws Exception {
        var matches = ServiceLoader.load(ModuleLayer.boot(), Provider.class).stream()
                .filter(entry -> "com.smushytaco.siliconrandom.jca".equals(entry.type().getModule().getName()))
                .toList();
        if (matches.size() != 1) throw new AssertionError("Expected one SiliconRandom provider");
        Provider provider = matches.getFirst().get();
        if (!"SiliconRandom".equals(provider.getName())) throw new AssertionError(provider);
        var rng = SecureRandom.getInstance("SiliconDRBG", provider);
        if (rng.getProvider() != provider) throw new AssertionError("Unexpected provider");
        rng.nextBytes(new byte[32]);
    }
}
