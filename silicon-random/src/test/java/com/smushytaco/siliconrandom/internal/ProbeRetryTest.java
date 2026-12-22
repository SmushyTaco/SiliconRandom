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
import com.smushytaco.siliconrandom.exception.SourceUnavailableException;
import com.smushytaco.siliconrandom.internal.ffm.NativeAccess;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.FailureReason;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises the CPU snapshot transition without requiring a failing Windows process on the host. */
@NullMarked
class ProbeRetryTest {
    /** Both compatible instructions stay disabled until a single explicit retry succeeds. */
    @Test
    @SuppressWarnings("java:S5961")
    void failedProbeIsCachedAndRetriesReplaceBothBindings() {
        var calls = new AtomicInteger();
        var failure = new NativeAccess.ProbeFailure(FailureReason.PROBE_COVERAGE_INCOMPLETE,
                "Incomplete processor coverage");
        var discovery = new Discovery((os, arch) -> {
            if (calls.incrementAndGet() <= 2) throw failure;
            return NativeAccess.cpu(os, arch);
        });
        boolean arm = discovery.architecture() == Architecture.AARCH64;
        var first = arm ? Source.RNDRRS : Source.RDSEED;
        var second = arm ? Source.RNDR : Source.RDRAND;
        var unrelated = arm ? Source.RDRAND : Source.RNDR;

        assertFalse(discovery.retryCpuDiscovery());
        assertEquals(0, calls.get());
        var before = discovery.sources();
        assertFalse(discovery.nativeLibraryLoaded());
        assertTrue(discovery.hardwareSources().isEmpty());
        assertTrue(discovery.available(Source.OS));
        assertTrue(discovery.available(Source.JDK));
        assertEquals(Availability.DISCOVERY_FAILED, before.get(first).availability());
        assertEquals(Availability.DISCOVERY_FAILED, before.get(second).availability());
        assertEquals(Availability.UNSUPPORTED_ARCHITECTURE, before.get(unrelated).availability());
        var error = assertThrowsExactly(SourceUnavailableException.class, () -> discovery.reader(first));
        assertSame(failure, error.getCause());
        assertEquals(FailureReason.PROBE_COVERAGE_INCOMPLETE, error.failureReason());
        assertEquals(error.failure(), before.get(first).failure().orElseThrow());
        assertTrue(error.hasRetryableFailure());
        assertTrue(error.getMessage().contains("Incomplete processor coverage"));
        assertEquals(1, calls.get());

        assertFalse(discovery.retryCpuDiscovery());
        assertEquals(Availability.DISCOVERY_FAILED, discovery.info(second).availability());
        assertTrue(discovery.retryCpuDiscovery());
        assertTrue(discovery.nativeLibraryLoaded());
        assertFalse(discovery.retryCpuDiscovery());
        assertEquals(3, calls.get());
        for (var source : new Source[] {first, second}) {
            var status = discovery.info(source).availability();
            assertTrue(status == Availability.AVAILABLE || status == Availability.UNSUPPORTED_CPU);
            assertEquals(Availability.DISCOVERY_FAILED, before.get(source).availability());
        }
        assertEquals(Availability.UNSUPPORTED_ARCHITECTURE, discovery.info(unrelated).availability());
    }
}
