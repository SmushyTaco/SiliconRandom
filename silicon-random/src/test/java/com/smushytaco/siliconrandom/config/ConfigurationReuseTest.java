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

package com.smushytaco.siliconrandom.config;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.Architecture;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/** Reusing a policy must never share a generator's runtime state. */
class ConfigurationReuseTest {
    /** Source validation must preserve caller order even when it differs from enum order. */
    @Test
    void customSourceListsAreValidatedWithoutReorderingOrRetainingTheInput() {
        var order = List.of(Source.values()).reversed();
        var input = new ArrayList<>(order);
        var policy = withSources(input);
        input.clear();
        var sources = policy.sources();
        assertEquals(order, sources);
        assertThrows(UnsupportedOperationException.class, sources::clear);
        assertThrows(IllegalArgumentException.class, () -> withSources(input));
        var invalidSources = Arrays.asList(Source.OS, null);
        assertThrows(NullPointerException.class, () -> withSources(invalidSources));

        for (var source : order) {
            var repeated = new ArrayList<>(order);
            repeated.add(source);
            assertThrows(IllegalArgumentException.class, () -> withSources(repeated));
        }
        var preferred = withSources(List.of(Source.JDK, Source.OS));
        var selected = TestSources.select(preferred, Engine.QUIET, source -> {
            assertEquals(Source.JDK, source);
            return (_, _) -> fail("Startup sampling is disabled");
        });
        assertEquals(Source.JDK, selected.source());
    }

    private static RandomConfig withSources(List<Source> sources) {
        return RandomConfig.defaults().toBuilder().sources(sources)
                .startupCheck(StartupCheck.NONE).configuration();
    }

    @Test
    @SuppressWarnings("DataFlowIssue")
    void presetsRemainImmutableAndEquivalentToValidatedBuilderPolicies() {
        for (var policy : List.of(
                RandomConfig.defaults(),
                RandomConfig.hardwareOnly(),
                RandomConfig.fast(),
                RandomConfig.freshEntropyOnly(),
                RandomConfig.operatingSystem())) {
            assertEquals(policy, policy.toBuilder().configuration());
            var sources = policy.sources();
            assertThrows(UnsupportedOperationException.class, sources::clear);
        }
        for (var source : Source.values()) {
            var pinned = RandomConfig.pinned(source);
            assertSame(pinned, RandomConfig.pinned(source));
            assertFalse(pinned.dynamicFallback());
            assertEquals(SiliconRandom.builder().sources(source).configuration(), pinned);
        }
        assertThrows(NullPointerException.class, () -> SiliconRandom.require(null));
        var builder = SiliconRandom.builder().sources(Source.JDK, Source.JDK);
        assertThrows(IllegalArgumentException.class, builder::configuration);
    }

    @Test
    void firstChoiceReportsAreSharedWithoutSkippingStartupOrCallbacks() {
        var calls = new AtomicInteger();
        var notifications = new ArrayList<Source>();
        var listener = new RandomListener() {
            @Override
            public void onSourceSelected(@NonNull Source source) {
                notifications.add(source);
            }
        };
        Function<Source, Reader> readers = _ -> (out, size) -> {
            calls.incrementAndGet();
            out.asSlice(0, size).fill((byte) 1);
            return size;
        };
        var os = TestSources.select(RandomConfig.operatingSystem(), listener, readers);
        var again = TestSources.select(RandomConfig.operatingSystem(), listener, readers);
        var jdk = TestSources.select(RandomConfig.pinned(Source.JDK), listener, readers);
        assertEquals(3, calls.get());
        assertEquals(List.of(Source.OS, Source.OS, Source.JDK), notifications);
        assertSame(os.selectionReport(), again.selectionReport());
        assertNotSame(os.selectionReport(), jdk.selectionReport());
        assertFalse(os.usedFallback());
        var attempts = os.selectionReport().attempts();
        assertEquals(1, attempts.size());
        assertThrows(UnsupportedOperationException.class, attempts::clear);
    }

    @Test
    void fallbackReportsKeepTheirOwnHistoryEvenWithTheSameFinalSource() {
        var wrong = SiliconRandom.capabilities().architecture() == Architecture.AARCH64
                ? Source.RDRAND : Source.RNDR;
        var direct = SiliconRandom.jdk().selectionReport();
        var fallback = SiliconRandom.prefer(wrong, Source.JDK).selectionReport();
        assertTrue(fallback.usedFallback());
        assertFalse(direct.usedFallback());
        assertEquals(2, fallback.attempts().size());
        assertEquals(wrong, fallback.attempts().getFirst().source());
        assertEquals(direct.attempts().getFirst(), fallback.attempts().getLast());
        assertSame(direct, SiliconRandom.jdk().selectionReport());
        assertEquals(1, direct.attempts().size());
    }

    @Test
    void concurrentReportsAndCountersRemainIndependent() throws Exception {
        var base = SiliconRandom.builder().sources(Source.JDK).startupCheck(StartupCheck.NONE)
                .configuration();
        var counted = base.toBuilder().statistics(true).configuration();
        var first = SiliconRandom.create(counted);
        var second = SiliconRandom.create(counted);
        var off = SiliconRandom.create(base);
        var disabled = off.statistics();
        assertSame(counted, first.configuration());
        assertSame(counted, second.configuration());
        assertNotSame(first, second);

        try (var pool = Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<Future<?>>();
            for (int i = 0; i < 4; i++) {
                jobs.add(pool.submit(() -> {
                    var bytes = new byte[127];
                    for (int j = 0; j < 256; j++) {
                        first.nextBytes(bytes);
                        assertEquals(bytes.length, off.generate(bytes).bytesFrom(Source.JDK));
                    }
                }));
            }
            for (var job : jobs) job.get();
        }
        assertEquals(1024, first.statistics().generationRequests());
        assertEquals(1024 * 127, first.statistics().bytesGenerated());
        assertEquals(0, second.statistics().generationRequests());
        assertFalse(disabled.enabled());
        assertSame(disabled, off.statistics());
        assertEquals(Set.of(Source.JDK), off.sourcesUsed());
    }

    @Test
    void startupChecksAndFallbackRunSeparatelyForEachSelection() {
        var config = SiliconRandom.builder().sources(Source.RDSEED, Source.RDRAND)
                .dynamicFallback(true).statistics(true).startupCheck(StartupCheck.BASIC)
                .configuration();
        var calls = new AtomicInteger();
        Function<Source, Reader> readers = source -> (out, size) -> {
            if (source == Source.RDSEED && calls.incrementAndGet() > 2) return 0;
            out.asSlice(0, size).fill((byte) 3);
            return size;
        };
        var first = TestSources.select(config, Engine.QUIET, readers);
        var second = TestSources.select(config, Engine.QUIET, readers);
        assertEquals(2, calls.get());
        assertEquals(0, first.statistics().generationRequests());
        first.nextLong();
        assertEquals(Source.RDRAND, first.activeSource());
        assertEquals(1, first.statistics().fallbackEvents());
        assertEquals(Source.RDSEED, second.activeSource());
        assertEquals(0, second.statistics().generationRequests());
        assertEquals(0, second.statistics().fallbackEvents());
    }

    /** All check modes round-trip without a lossy boolean conversion or retained listener. */
    @Test
    void startupPoliciesRemainImmutableValues() {
        var original = RandomConfig.defaults();
        assertEquals(StartupCheck.BASIC, original.startupCheck());
        var builder = original.toBuilder();
        for (var check : StartupCheck.values()) {
            var policy = builder.startupCheck(check).configuration();
            var copy = policy.toBuilder().configuration();
            assertEquals(check, policy.startupCheck());
            assertEquals(policy, copy);
            assertEquals(policy.hashCode(), copy.hashCode());
            assertEquals(original.equals(policy), check == StartupCheck.BASIC);
        }
        assertEquals(StartupCheck.BASIC, original.startupCheck());
        assertEquals(0, RandomConfig.class.getConstructors().length);
    }
}
