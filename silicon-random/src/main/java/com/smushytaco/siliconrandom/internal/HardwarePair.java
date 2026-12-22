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
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.GenerationTimeoutException;
import com.smushytaco.siliconrandom.exception.RetryLimitExceededException;
import com.smushytaco.siliconrandom.exception.SourceUnavailableException;
import com.smushytaco.siliconrandom.exception.StartupCheckException;
import com.smushytaco.siliconrandom.listener.RandomListener;
import org.jspecify.annotations.Nullable;

import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.lang.ref.WeakReference;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/** Shared recovery window. Native operations always run outside the state lock. */
final class HardwarePair {
    private final RecoveryPolicy policy;
    static final Map<Source, Source> PAIRS =
            Map.of(Source.RDSEED, Source.RDRAND, Source.RNDRRS, Source.RNDR);

    private static final Map<Source, Set<Source>> CONTRIBUTORS;

    static {
        var labels = new EnumMap<Source, Set<Source>>(Source.class);
        PAIRS.forEach((primary, alternate) -> labels.put(primary, Set.of(primary, alternate)));
        CONTRIBUTORS = Map.copyOf(labels);
    }

    /** Returns the shared labels for a request that used both instructions. */
    Set<Source> contributors() {
        return CONTRIBUTORS.get(preferred);
    }

    static @Nullable HardwarePair resolve(
            RandomConfig config,
            Source selected,
            Reader reader,
            Function<Source, Supplier<Reader>> factories,
            Map<Source, Reader> stalled,
            RandomListener listener) {
        if (!config.dynamicFallback()) return null;
        Source alternate = PAIRS.get(selected);
        if (alternate != null
                && config.sources().indexOf(alternate) > config.sources().indexOf(selected)) {
            var factory = factories.apply(alternate);
            if (factory instanceof Discovery.Rejected rejected) {
                listener.onSourceUnavailable(rejected.info());
                return null;
            }
            try {
                Reader partner = factory.get();
                if (config.startupCheck() == StartupCheck.EXTENDED) {
                    Engine.checkStartup(alternate, partner, config);
                }
                return new HardwarePair(
                        selected,
                        reader,
                        alternate,
                        partner,
                        selected,
                        System::nanoTime,
                        config.recoveryPolicy());
            } catch (SourceUnavailableException
                    | StartupCheckException
                    | RetryLimitExceededException
                    | GenerationTimeoutException unsupported) {
                listener.onSourceUnavailable(SourceSelector.rejection(alternate, unsupported));
                return null;
            }
        }
        // If the startup probe exhausted its retries, keep the original reader for recovery.
        for (var entry : stalled.entrySet()) {
            if (PAIRS.get(entry.getKey()) == selected) {
                return new HardwarePair(
                        entry.getKey(),
                        entry.getValue(),
                        selected,
                        reader,
                        selected,
                        System::nanoTime,
                        config.recoveryPolicy());
            }
        }
        return null;
    }

    final Source preferred;
    final Reader primary;
    final Source fallback;
    private final Reader alternate;
    private final LongSupplier clock;
    private volatile Source active;
    private int window;
    @SuppressWarnings("java:S3077")
    private volatile @Nullable Allowance allowance;

    /** A reservation always belongs to one deadline, even if a new window opens concurrently. */
    private static final class Allowance {
        private static final VarHandle REMAINING_HANDLE;

        static {
            try {
                REMAINING_HANDLE =
                        MethodHandles.lookup().findVarHandle(Allowance.class, "remaining", int.class);
            } catch (ReflectiveOperationException failure) {
                throw new ExceptionInInitializerError(failure);
            }
        }

        private final long deadline;
        @SuppressWarnings("FieldMayBeFinal")
        private volatile int remaining;

        Allowance(int remaining, long deadline) {
            this.remaining = remaining;
            this.deadline = deadline;
        }

        /** Atomically claim at most the bytes still available in this specific window. */
        int reserve(int size) {
            int left = remaining;
            while (left > 0) {
                int n = Math.min(left, size);
                int observed = (int) REMAINING_HANDLE.compareAndExchange(this, left, left - n);
                if (observed == left) return n;
                left = observed;
            }
            return 0;
        }
    }

    HardwarePair(
            Source preferred,
            Reader primary,
            Source fallback,
            Reader alternate,
            Source initial,
            LongSupplier clock) {
        this(preferred, primary, fallback, alternate, initial, clock, RecoveryPolicy.defaults());
    }

    HardwarePair(
            Source preferred,
            Reader primary,
            Source fallback,
            Reader alternate,
            Source initial,
            LongSupplier clock,
            RecoveryPolicy policy) {
        this.policy = policy;
        this.preferred = preferred;
        this.primary = primary;
        this.fallback = fallback;
        this.alternate = alternate;
        this.active = initial;
        this.clock = clock;
    }

    Source active() {
        return active;
    }

    /** Per-fill bookkeeping only. No output bytes or generator references are retained. */
    static final class Batch implements AutoCloseable {
        // An idle pool thread must not keep the library's class loader alive.
        @SuppressWarnings("java:S5164")
        private static final ThreadLocal<@Nullable WeakReference<Batch>> CACHE = new ThreadLocal<>();
        private boolean busy;
        int preferredBytes;
        int fallbackBytes;
        int attempts;
        boolean stalled;
        boolean recovered;
        boolean switched;
        boolean recheckPrimary;

        /** Nested reads and virtual threads get independent, uncached state. */
        static Batch borrow() {
            if (Thread.currentThread().isVirtual()) return new Batch();
            var ref = CACHE.get();
            var batch = ref == null ? null : ref.get();
            if (batch == null) {
                batch = new Batch();
                CACHE.set(new WeakReference<>(batch));
            } else if (batch.busy) {
                return new Batch();
            }
            batch.busy = true;
            return batch;
        }

        /** Discard a pending preferred-source recheck even if a callback aborted the fill. */
        @Override
        public void close() {
            // read() overwrites all other result fields before they are consumed.
            recheckPrimary = false;
            busy = false;
        }
    }

    // An in-flight reservation may finish after a transition. A stale reservation
    // must never consume bytes from a newer window or defer a preferred-source probe.
    private int reserve(int size) {
        var current = allowance;
        if (current == null || clock.getAsLong() - current.deadline >= 0) return 0;
        int n = current.reserve(size);
        return allowance == current ? n : 0;
    }

    private synchronized int miss(int size, boolean madeProgress) {
        window =
                madeProgress || window == 0
                        ? policy.initialBytes()
                        : (int) Math.min(2L * window, policy.maximumBytes());
        int n = Math.min(window, size);
        allowance =
                window == n
                        ? null
                        : new Allowance(
                                window - n,
                                clock.getAsLong() + policy.maximumDelay().toNanos());
        return n;
    }

    private synchronized void retryPrimary() {
        allowance = null;
    }

    private Batch complete(Batch batch, int first, int second, boolean stalled) {
        batch.preferredBytes = first;
        batch.fallbackBytes = second;
        batch.stalled = stalled;
        // An uninterrupted run on the alternate has no shared state to change.
        // The volatile read orders this completion relative to concurrent transitions.
        if (!stalled && first == 0 && second > 0 && active == fallback) {
            batch.recovered = false;
            batch.switched = false;
        } else {
            publish(batch, first, second, stalled);
        }
        return batch;
    }

    // Commit mixed transitions and recovery state together. Never hold the monitor
    // across a native call or listener notification.
    private synchronized void publish(Batch batch, int first, int second, boolean stalled) {
        if (stalled) allowance = null;
        if (first > 0 && second == 0) {
            allowance = null;
            window = 0;
        }
        boolean recovered = first > 0 && active == fallback;
        boolean switched = second > 0 && (first > 0 || active == preferred);
        if (second > 0) active = fallback;
        else if (first > 0) active = preferred;
        batch.recovered = recovered;
        batch.switched = switched;
    }

    @SuppressWarnings("java:S1181")
    Batch read(MemorySegment out, int size, Batch batch) {
        int first = 0;
        // Count only word attempts reported by a completed read. A throwing backend
        // gives no indication whether it reached the instruction at all.
        batch.attempts = 0;
        // A different request may have opened another window since our alternate
        // stalled. This request still owes the preferred source an immediate attempt.
        int requested = batch.recheckPrimary ? 0 : reserve(size);
        batch.recheckPrimary = false;
        boolean triedPrimary = requested == 0;
        if (triedPrimary) {
            first = Engine.read(preferred, primary, out, size);
            batch.attempts = (first + 7) / 8;
            if (first == size) return complete(batch, first, 0, false);
            batch.attempts++;
            requested = miss(size - first, first > 0);
        }
        int second;
        try {
            second =
                    Engine.read(
                            fallback,
                            alternate,
                            first == 0 ? out : out.asSlice(first, requested),
                            requested);
        } catch (RuntimeException | Error error) {
            retryPrimary();
            throw error;
        }
        boolean shortRead = second < requested;
        batch.attempts += (second + 7) / 8 + (shortRead ? 1 : 0);
        if (shortRead && !triedPrimary) {
            retryPrimary();
            batch.recheckPrimary = true;
        }
        return complete(batch, first, second, shortRead && triedPrimary);
    }
}
