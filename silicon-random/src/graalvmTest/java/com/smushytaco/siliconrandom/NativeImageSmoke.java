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
import com.smushytaco.siliconrandom.exception.NativeLibraryIntegrityException;
import com.smushytaco.siliconrandom.exception.NativeLibraryLoadException;
import com.smushytaco.siliconrandom.exception.NoAvailableSourceException;
import com.smushytaco.siliconrandom.exception.RetryLimitExceededException;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.jca.SiliconRandomProvider;
import com.smushytaco.siliconrandom.jca.SiliconSecureRandom;
import com.smushytaco.siliconrandom.kotlin.ExtensionsKt;
import com.smushytaco.siliconrandom.platform.*;
import kotlin.Unit;
import org.jspecify.annotations.NullMarked;

import java.lang.foreign.Arena;
import java.lang.foreign.ValueLayout;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

/** Standalone verification of the three packaged libraries without JUnit in the native image. */
@NullMarked
public final class NativeImageSmoke {
    private NativeImageSmoke() {}

    /**
     * Exercises real host backends, the adapters and deterministic failure paths.
     *
     * @throws GeneralSecurityException if the SiliconDRBG service cannot be instantiated
     */
    static void main() throws GeneralSecurityException {
        checkSourceDiagnostics();
        var capabilities = SiliconRandom.capabilities();
        if (!capabilities.nativeLibraryLoaded())
            throw new AssertionError("CPU helper unavailable: " + capabilities.sources());
        var bytes = new byte[32];
        SiliconRandom.os().nextBytes(bytes);
        SiliconRandom.jdk().nextBytes(bytes);
        var random = SiliconRandom.auto();
        random.nextBytes(bytes);
        var uuid = random.nextUUID();
        if (uuid.version() != 4 || uuid.variant() != 2) throw new AssertionError("Invalid UUID");
        for (int i = 0; i < 64; i++) {
            int value = random.nextInt(-7, 13);
            long wide = random.nextLong(1L << 40, (1L << 40) + 101);
            if (value < -7 || value >= 13 || wide < (1L << 40) || wide >= (1L << 40) + 101)
                throw new AssertionError("Out-of-range bounded result");
        }
        try (var arena = Arena.ofConfined()) {
            var target = arena.allocate(34).fill((byte) 42);
            random.nextBytes(target, 1, 32);
            if (target.get(ValueLayout.JAVA_BYTE, 0) != 42 || target.get(ValueLayout.JAVA_BYTE, 33) != 42)
                throw new AssertionError("Write outside the requested segment");
        }
        var incompatible = capabilities.architecture() == Architecture.AARCH64 ? Source.RDRAND : Source.RNDR;
        var fallback = SiliconRandom.builder().sources(incompatible, Source.OS).build();
        if (fallback.source() != Source.OS || !fallback.selectionReport().usedFallback())
            throw new AssertionError("Expected startup fallback to the OS");
        var rejection = fallback.selectionReport().attempts().getFirst();
        if (rejection.failureReason().orElseThrow() != FailureReason.UNSUPPORTED_ARCHITECTURE
                || rejection.failure().orElseThrow().stage() != FailureStage.DISCOVERY
                || rejection.retryable() || !rejection.failure().equals(incompatible.info().failure()))
            throw new AssertionError("Incorrect fallback reason: " + rejection);
        fallback.nextBytes(bytes);
        verifyAdapters(bytes);
        verifyRetries();
    }

    /** Calls the Kotlin DSL and adapter, direct JCA wrapper and explicitly selected provider. */
    private static void verifyAdapters(byte[] bytes) throws GeneralSecurityException {
        var kotlin = ExtensionsKt.siliconRandom(scope -> {
            scope.sources(Source.JDK);
            return Unit.INSTANCE;
        });
        if (kotlin.source() != Source.JDK) throw new AssertionError("Kotlin DSL ignored the selected source");
        ExtensionsKt.asKotlinRandom(kotlin).nextBytes(bytes);
        SiliconSecureRandom.create().nextBytes(bytes);
        var drbg = SecureRandom.getInstance(SiliconRandomProvider.ALGORITHM, new SiliconRandomProvider());
        drbg.nextBytes(bytes);
        drbg.reseed();
        drbg.nextBytes(bytes);
    }

    /** Scripts misses without executing an unsupported instruction or depending on entropy starvation. */
    private static void verifyRetries() {
        var config = SiliconRandom.builder().startupCheck(StartupCheck.NONE).configuration();
        var calls = new AtomicInteger();
        var pair = SiliconRandom.select(config, Engine.QUIET, source -> (out, size) -> {
            if (source == Source.RDSEED && calls.getAndIncrement() == 0) return 0;
            out.asSlice(0, size).fill((byte) 42);
            return size;
        });
        var report = pair.generate(new byte[16]);
        if (report.fallbackEvents() != 1 || report.recoveryEvents() != 1)
            throw new AssertionError("Hardware fallback or recovery missing: " + report);

        var fixed = config.toBuilder().sources(Source.RDSEED).maxRetries(16)
                .retryTimeout(Duration.ofSeconds(10)).configuration();
        var attempts = new AtomicInteger();
        var transientStall = SiliconRandom.select(fixed, Engine.QUIET, _ -> (out, size) -> {
            if (attempts.getAndIncrement() == 0) return 0;
            out.asSlice(0, size).fill((byte) 42);
            return size;
        });
        var retried = transientStall.generate(new byte[8]);
        if (retried.hardwareRetries() != 1 || retried.bytesFrom(Source.RDSEED) != 8)
            throw new AssertionError("Expected a successful second attempt: " + retried);

        var broken = SiliconRandom.select(fixed, Engine.QUIET, _ -> (_, _) -> {
            throw new IllegalStateException("injected fault");
        });
        var health = broken.probe().failure().orElseThrow();
        if (health.stage() != FailureStage.HEALTH_PROBE || health.reason() != FailureReason.HARDWARE_FAILURE)
            throw new AssertionError(health);

        var startup = fixed.toBuilder().startupCheck(StartupCheck.BASIC).maxRetries(0).configuration();
        try {
            SiliconRandom.select(startup, Engine.QUIET, _ -> (_, _) -> 0);
            throw new AssertionError("Expected startup rejection");
        } catch (RetryLimitExceededException expected) {
            if (expected.failureStage() != FailureStage.STARTUP_PROBE
                    || expected.failureReason() != FailureReason.RETRY_LIMIT_EXCEEDED
                    || !(expected.getCause() instanceof RetryLimitExceededException original)
                    || original.failureStage() != FailureStage.GENERATION)
                throw new AssertionError("Incorrect startup failure", expected);
        }

        attempts.set(0);
        var stalled = SiliconRandom.select(fixed, Engine.QUIET, _ -> (_, _) -> {
            attempts.incrementAndGet();
            return 0;
        });
        try {
            stalled.nextLong();
            throw new AssertionError("Expected the retry budget to be exhausted");
        } catch (RetryLimitExceededException expected) {
            if (attempts.get() != 17 || expected.failureReason() != FailureReason.RETRY_LIMIT_EXCEEDED
                    || expected.failureStage() != FailureStage.GENERATION
                    || expected.hasRetryableFailure() || expected.hasIntegrityFailure()) throw new AssertionError("Invalid retry failure", expected);
        }
    }

    /** Exercises derived source metadata and mixed aggregate failures on every native target. */
    private static void checkSourceDiagnostics() {
        if (Source.JDK.backend() != Backend.JCA || Source.OS.info().nativeWordSize() != 0
                || Source.RDSEED.info().backend() != Backend.FFM || Source.RNDR.nativeWordSize() != 64)
            throw new AssertionError("Incorrect source metadata");
        var policy = SiliconRandom.builder().sources(Source.RDSEED, Source.RDRAND).configuration();
        try {
            SiliconRandom.select(policy, Engine.QUIET, source -> {
                if (source == Source.RDSEED)
                    throw new NativeLibraryIntegrityException(source, new Failure(
                            FailureStage.DISCOVERY, FailureReason.NATIVE_DIGEST_MISMATCH, "digest"));
                throw new NativeLibraryLoadException(source, new Failure(
                        FailureStage.DISCOVERY, FailureReason.NATIVE_IO_FAILED, "I/O"));
            });
            throw new AssertionError("Expected an aggregate rejection");
        } catch (NoAvailableSourceException error) {
            if (!error.hasIntegrityFailure() || !error.hasRetryableFailure()
                    || error.failureReason() != FailureReason.NO_AVAILABLE_SOURCE)
                throw new AssertionError("Incorrect aggregate flags", error);
        }
    }
}
