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
import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.exception.*;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Checks the boundary between startup sampling and ordinary generation. */
@NullMarked
class StartupFailureTest {
    /** The coarse status remains available without exposing a conversion method or a generic reason. */
    @Test
    @SuppressWarnings("JavaReflectionMemberAccess")
    void publicApiKeepsOnlyTheAvailabilityCategory() {
        assertThrows(NoSuchMethodException.class,
                () -> RandomGenerationException.class.getMethod("asStartupFailure"));
        assertThrows(IllegalArgumentException.class, () -> FailureReason.valueOf("STARTUP_PROBE_FAILED"));
        var failure = new StartupCheckException(Source.RDSEED).failure();
        assertEquals(Availability.STARTUP_PROBE_FAILED, Availability.forRejection(failure));
        assertEquals(FailureReason.STARTUP_CHECK_FAILED, failure.reason());
    }

    /** A reader may reuse an exception. Each startup attempt needs a fresh, correctly typed wrapper. */
    @Test
    void startupPreservesSpecificErrorsWithoutMutatingTheOriginal() {
        for (var error : List.of(
                new RandomGenerationException(Source.JDK, "reader failed"),
                new RetryLimitExceededException(Source.RDSEED, "retries exhausted"),
                new GenerationTimeoutException(Source.RDSEED, "timeout"),
                new HardwareFailureException(Source.RDSEED, "instruction failed"),
                new NativeRandomException("nativeRead", 17, "service failed"))) {
            var source = error.source();
            var config = RandomConfig.pinned(source);
            Reader broken = (_, _) -> { throw error; };
            var original = error.failure();
            var first = assertThrowsExactly(error.getClass(), () -> Engine.checkStartup(source, broken, config));
            var second = assertThrowsExactly(error.getClass(), () -> Engine.checkStartup(source, broken, config));
            assertNotSame(first, second);
            assertSame(error, first.getCause());
            assertSame(error, second.getCause());
            assertSame(original, error.failure());
            assertEquals(FailureStage.GENERATION, original.stage());
            assertEquals(FailureStage.STARTUP_PROBE, first.failureStage());
            assertEquals(Availability.STARTUP_PROBE_FAILED, Availability.forRejection(first.failure()));
            assertEquals(original.reason(), first.failureReason());
            assertEquals(original.diagnostic(), first.getMessage());
            assertEquals(source, first.source());
            assertEquals(first.failure(), second.failure());
        }
    }

    /** A failure that already describes startup must not acquire a duplicate cause. */
    @Test
    void startupCheckFailureIsNotWrappedAgain() {
        var config = RandomConfig.pinned(Source.RNDR);
        var original = new StartupCheckException(Source.RNDR);
        Reader failed = (_, _) -> { throw original; };
        var reported = assertThrowsExactly(StartupCheckException.class,
                () -> Engine.checkStartup(Source.RNDR, failed, config));
        assertSame(original, reported);
        assertNull(reported.getCause());
    }
}
