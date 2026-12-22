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
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.*;
import com.smushytaco.siliconrandom.internal.jfr.Events;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.Failure;
import com.smushytaco.siliconrandom.platform.FailureStage;
import com.smushytaco.siliconrandom.report.GenerationReport;
import com.smushytaco.siliconrandom.report.HealthReport;
import com.smushytaco.siliconrandom.report.RandomStatistics;
import org.jspecify.annotations.Nullable;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;

import static java.lang.foreign.ValueLayout.JAVA_LONG;

/** Bounded reads. State associated with a request lives only on the calling thread. */
public final class Engine {
    /** No-op listener shared by generators without callbacks. */
    public static final RandomListener QUIET = new RandomListener() {};

    // A synchronous listener can reenter any generator on this thread before the
    // current word is returned or the current batch reaches its heap destination.
    // Store only JDK objects on worker threads so an idle pool cannot pin our class loader.
    private static final int CACHE_LIMIT = 8192;
    @SuppressWarnings("java:S5164")
    private static final ThreadLocal<@Nullable MemorySegment> JDK_WORD =
            ThreadLocal.withInitial(() -> MemorySegment.ofArray(new byte[Long.BYTES]));
    @SuppressWarnings("java:S5164")
    private static final ThreadLocal<@Nullable MemorySegment> WORD =
            ThreadLocal.withInitial(() -> Arena.ofAuto().allocate(JAVA_LONG));
    private static final int UUID_BYTES = 2 * Long.BYTES;
    @SuppressWarnings("java:S5164")
    private static final ThreadLocal<@Nullable MemorySegment> JDK_UUID =
            ThreadLocal.withInitial(() -> MemorySegment.ofArray(new byte[UUID_BYTES]));
    @SuppressWarnings("java:S5164")
    private static final ThreadLocal<@Nullable MemorySegment> NATIVE_UUID =
            ThreadLocal.withInitial(() -> Arena.ofAuto().allocate(UUID_BYTES, Long.BYTES));
    @SuppressWarnings("java:S5164")
    private static final ThreadLocal<@Nullable MemorySegment> SCRATCH =
            ThreadLocal.withInitial(() -> Arena.ofAuto().allocate(CACHE_LIMIT, Long.BYTES));

    @SuppressWarnings({"java:S5164", "ThreadLocalSetWithNull"})
    private static @Nullable MemorySegment borrow(ThreadLocal<@Nullable MemorySegment> slot) {
        var memory = slot.get();
        if (memory != null) slot.set(null);
        return memory;
    }

    private static final Map<Source, Set<Source>> SINGLETONS = labels();

    private static Map<Source, Set<Source>> labels() {
        var labels = new EnumMap<Source, Set<Source>>(Source.class);
        for (Source source : Source.values()) labels.put(source, Set.of(source));
        return Collections.unmodifiableMap(labels);
    }

    final Source source;
    private final Set<Source> primaryLabel;
    final Reader reader;
    private final RandomConfig config;
    private final LongSupplier retryClock;
    private final RandomListener listener;
    private final @Nullable HardwarePair pair;
    private volatile boolean usedPrimary;
    private volatile boolean usedAlternate;
    private final @Nullable Counters counters;

    /**
     * Creates a fixed-source engine for direct instruction reads.
     *
     * @param source affected randomness source
     * @param reader backend supplying the requested bytes
     * @param config immutable generator policy
     * @param listener callbacks for the generator
     */
    public Engine(Source source, Reader reader, RandomConfig config, RandomListener listener) {
        this(source, reader, config, listener, null);
    }

    Engine(
            Source source,
            Reader reader,
            RandomConfig config,
            RandomListener listener,
            @Nullable HardwarePair pair) {
        this(source, reader, config, listener, pair, System::nanoTime);
    }

    Engine(
            Source source,
            Reader reader,
            RandomConfig config,
            RandomListener listener,
            @Nullable HardwarePair pair,
            LongSupplier retryClock) {
        this(source, reader, config, listener, pair, retryClock,
                config.statisticsEnabled() ? new Counters() : null);
    }

    private Engine(
            Source source,
            Reader reader,
            RandomConfig config,
            RandomListener listener,
            @Nullable HardwarePair pair,
            LongSupplier retryClock,
            @Nullable Counters counters) {
        this.counters = counters;
        this.retryClock = retryClock;
        this.pair = pair;
        this.source = pair == null ? source : pair.preferred;
        this.primaryLabel = SINGLETONS.get(this.source);
        this.reader = pair == null ? reader : pair.primary;
        this.config = config;
        this.listener = listener;
    }

    private static void pause(RetryStrategy strategy, int retry, long remaining) {
        switch (strategy) {
            case IMMEDIATE -> {
                // Retry immediately without spinning, yielding, or parking.
            }
            case SPIN_WAIT -> Thread.onSpinWait();
            case YIELD -> Thread.yield();
            case BACKOFF -> LockSupport.parkNanos(Math.min(remaining, 1L << Math.min(retry, 20)));
            case ADAPTIVE -> {
                if (retry <= 16) Thread.onSpinWait();
                else if (retry <= 32) Thread.yield();
                else LockSupport.parkNanos(Math.min(remaining, 1L << Math.min(retry - 32, 20)));
            }
        }
    }

    /**
     * Validates the count returned by a backend and translates its failures.
     *
     * @param source affected randomness source
     * @param reader backend supplying the requested bytes
     * @param out writable output region
     * @param length requested byte count
     * @return the number of bytes supplied
     */
    public static int read(Source source, Reader reader, MemorySegment out, int length) {
        try {
            int done = reader.read(out, length);
            if (done < 0
                    || done > length
                    || (done < length && (!source.isHardware() || done % 8 != 0)))
                throw new IllegalStateException("Invalid backend byte count");
            return done;
        } catch (Throwable cause) {
            throw readFailure(source, cause);
        }
    }

    /** Preserve the same error and listener semantics for array and segment reads. */
    private static RandomGenerationException readFailure(Source source, Throwable cause) {
        if (cause instanceof RandomGenerationException known) return known;
        if (cause instanceof Error error) throw error;
        RandomGenerationException error =
                source.isHardware()
                        ? new HardwareFailureException(source, "Instruction read failed")
                        : new RandomGenerationException(source, "Randomness service failed");
        error.initCause(cause);
        return error;
    }

    /**
     * Returns the primary source, even while its partner supplies bytes.
     *
     * @return the primary source
     */
    public Source preferredSource() {
        return source;
    }

    /**
     * Returns the currently active source.
     *
     * @return the last active source
     */
    public Source activeSource() {
        return pair == null ? source : pair.active();
    }

    /**
     * Returns contributors across all completed requests.
     *
     * @return the immutable set of contributors
     */
    public Set<Source> sourcesUsed() {
        return contributors(usedPrimary, usedAlternate);
    }

    /**
     * Returns the immutable labels for one set of contributions.
     *
     * @param primary whether the preferred source supplied bytes
     * @param alternate whether the paired source supplied bytes
     * @return the labels for this combination of sources
     */
    public Set<Source> contributors(boolean primary, boolean alternate) {
        if (pair != null && alternate) {
            return primary ? pair.contributors() : SINGLETONS.get(pair.fallback);
        }
        return primary ? primaryLabel : Set.of();
    }

    /** Only allocated by the explicit report API. */
    private static final class Measurement {
        long attempts;
        long retries;
        long switches;
        long recoveries;
        long nanos;
    }

    static void checkStartup(Source source, Reader reader, RandomConfig config) {
        if (config.startupCheck() == StartupCheck.NONE) return;
        try {
            sampleStartup(source, reader, config);
        } catch (RandomGenerationException error) {
            throw StartupFailures.from(error);
        }
    }

    private static void sampleStartup(Source source, Reader reader, RandomConfig config) {
        // Startup draws never contribute to the selected generator's statistics.
        var engine = new Engine(source, reader, config, QUIET, null, System::nanoTime, null);
        long previous = engine.word(false);
        if (config.startupCheck() == StartupCheck.BASIC) return;
        int run = 1;
        for (int i = 1; i < 16; i++) {
            long value = engine.word(false);
            run = value == previous ? run + 1 : 1;
            if (run >= 4) throw new StartupCheckException(source);
            previous = value;
        }
    }

    /**
     * Fills the destination and reports completed work.
     *
     * @param target writable destination
     * @return a report for this request
     */
    public GenerationReport generate(MemorySegment target) {
        var report = new Measurement();
        long alternate = fill(target, true, report);
        return result(report, target.byteSize(), alternate);
    }

    /**
     * Fills the destination and reports completed work.
     *
     * @param array destination array
     * @param from first destination index
     * @param size requested byte count
     * @return a report for this request
     */
    public GenerationReport generate(byte[] array, int from, int size) {
        var report = new Measurement();
        long alternate = fillArray(array, from, size, report);
        return result(report, size, alternate);
    }

    private GenerationReport result(Measurement report, long size, long alternate) {
        return new GenerationReport(
                size,
                Counters.totals(source, pair, size - alternate, alternate),
                report.switches,
                report.recoveries,
                report.attempts,
                report.retries,
                Duration.ofNanos(report.nanos));
    }

    /**
     * Fills a writable segment and returns the number of alternate bytes.
     *
     * @param target writable destination
     * @param measure whether to include this request in statistics and events
     * @return the number of bytes supplied by the alternate source
     */
    public long fill(MemorySegment target, boolean measure) {
        return fill(target, measure, null);
    }

    private long fill(MemorySegment target, boolean measure, @Nullable Measurement report) {
        if (target.isReadOnly()) throw new IllegalArgumentException("Read-only destination");
        if (!target.scope().isAlive()) throw new IllegalStateException("Closed destination");
        if (!target.isAccessibleBy(Thread.currentThread())) throw new WrongThreadException();
        return fill(target, null, 0, target.byteSize(), measure, report);
    }

    /**
     * Fills the requested array region using the configured sources.
     *
     * @param array destination array
     * @return the number of bytes supplied by the alternate source
     */
    public long fillArray(byte[] array) {
        return fillArray(array, 0, array.length, null);
    }

    /**
     * Fills the requested array region using the configured sources.
     *
     * @param array destination array
     * @param from first destination index
     * @param size requested byte count
     */
    public void fillArray(byte[] array, int from, int size) {
        fillArray(array, from, size, null);
    }

    /** Validate before touching a reader, including for empty ranges. */
    private long fillArray(byte[] array, int from, int size, @Nullable Measurement report) {
        Objects.checkFromIndexSize(from, size, array.length);
        return fill(null, array, from, size, true, report);
    }

    /** Exactly one destination is supplied. Only native backends stage heap output off-heap. */
    @SuppressWarnings({"java:S3358", "java:S1181", "java:S1141"})
    private long fill(
            @Nullable MemorySegment target,
            byte @Nullable [] array,
            int from,
            long size,
            boolean measure,
            @Nullable Measurement report) {
        if (size == 0) return 0;
        var stats = measure ? counters : null;
        boolean countTime = stats != null || report != null;
        var timer = measure ? Events.begin(source, size) : null;
        long start = countTime ? System.nanoTime() : 0;
        long firstFailure = 0;
        long offset = 0;
        long alternate = 0;
        long words = 0;
        long extra = 0;
        long switches = 0;
        long recovered = 0;
        Source stalledSource = pair == null ? source : pair.fallback;
        int retry = 0;
        boolean retryPending = false;
        // The SUN DRBG can fill a complete heap array directly. Preserve the array identity
        // even above the native chunk limit. Slices use a bounded buffer inside JdkReader.
        final int limit = reader instanceof JdkReader ? Integer.MAX_VALUE : 65536;
        boolean staging = !(reader instanceof JdkReader) && (target == null || !target.isNative());
        MemorySegment cached =
                staging && !Thread.currentThread().isVirtual()
                        ? borrow(SCRATCH)
                        : null;
        // Reuse the same bounded staging area for larger heap requests. Direct fills
        // and uncached (virtual or nested) calls retain the native batch limit.
        final int batchLimit = cached == null ? limit : CACHE_LIMIT;
        boolean success = false;
        try (Arena arena = staging && cached == null ? Arena.ofConfined() : null) {
            MemorySegment scratch =
                    cached != null
                            ? cached
                            : arena != null ? arena.allocate(Math.min(size, limit), 8) : target;
            try (var batch = pair == null ? null : HardwarePair.Batch.borrow();
                 var _ = reader.beginFill()) {
                if (array != null && reader instanceof JdkReader jdk) {
                    try {
                        jdk.readArray(array, from, (int) size);
                    } catch (Exception cause) {
                        throw readFailure(source, cause);
                    }
                } else {
                    while (offset < size) {
                        int count = (int) Math.min(size - offset, batchLimit);
                        MemorySegment buffer =
                                staging
                                        ? scratch
                                        : offset == 0 && count == size
                                                ? target
                                                : Objects.requireNonNull(target).asSlice(offset, count);
                        if (retry > 0) {
                            checkDeadline(stalledSource, firstFailure, config.retryTimeout().toNanos());
                            // An alternate-only miss can require an immediate preferred read
                            // within this same retry round. Check its deadline but count it once.
                            if (retryPending) {
                                extra++;
                                retryPending = false;
                            }
                        }
                        int done;
                        boolean stalled;
                        if (pair == null) {
                            done = read(source, reader, Objects.requireNonNull(buffer), count);
                            stalled = done < count;
                            if (source.isHardware()) words += (done + 7L) / 8 + (stalled ? 1 : 0);
                        } else {
                            try {
                                pair.read(Objects.requireNonNull(buffer), count, batch);
                            } finally {
                                // The partner may throw after the preferred read reported progress.
                                words += batch.attempts;
                            }
                            done = batch.preferredBytes + batch.fallbackBytes;
                            alternate += batch.fallbackBytes;
                            stalled = batch.stalled;
                        }
                        if (done > 0) retry = 0;
                        // Charge synchronous notifications and copying to the detected stall.
                        if (stalled && retry == 0) firstFailure = retryClock.getAsLong();
                        if (pair != null) {
                            if (batch.recovered) {
                                recovered++;
                                Events.transition(pair.fallback, source, true);
                            }
                            if (batch.switched) {
                                switches++;
                                Events.transition(source, pair.fallback, false);
                            }
                            // A mixed batch has already committed both transitions. Publish
                            // their metadata before either synchronous callback can throw.
                            if (batch.recovered) listener.onRecovery(pair.fallback, source);
                            if (batch.switched) listener.onFallback(source, pair.fallback);
                        }
                        if (staging) {
                            if (array != null) {
                                // The validated range bounds both the cast and the addition.
                                MemorySegment.copy(
                                        buffer, ValueLayout.JAVA_BYTE, 0, array, from + (int) offset, done);
                            } else {
                                MemorySegment.copy(buffer, 0, Objects.requireNonNull(target), offset, done);
                            }
                        }
                        offset += done;
                        if (!stalled) continue;
                        if (retry >= config.maxRetries())
                            throw new RetryLimitExceededException(
                                    stalledSource, "Retry limit reached for " + stalledSource);
                        long budget = config.retryTimeout().toNanos();
                        long remaining = budget - (retryClock.getAsLong() - firstFailure);
                        if (remaining > 0) pause(config.retryStrategy(), ++retry, remaining);
                        checkDeadline(stalledSource, firstFailure, budget);
                        if (measure) Events.retry(stalledSource, retry);
                        listener.onRetry(stalledSource, retry);
                        retryPending = true;
                    }
                }
            } finally {
                // A failing reader can write before reporting progress. Wipe the largest
                // requested prefix, even if the final batch was shorter or never returned.
                if (cached != null) {
                    cached.asSlice(0, Math.min(size, batchLimit)).fill((byte) 0);
                } else if (staging) {
                    scratch.fill((byte) 0);
                }
            }
            if (measure) {
                if (alternate < size && !usedPrimary) usedPrimary = true;
                if (alternate > 0 && !usedAlternate) usedAlternate = true;
            }
            if (stats != null) {
                stats.completed(size, alternate);
            }
            success = true;
            return alternate;
        } catch (RandomGenerationException failure) {
            if (measure) Events.failure(failure);
            try {
                listener.onFailure(failure.source(), failure);
            } catch (Throwable callback) {
                // JVM listeners (including Kotlin) can throw checked exceptions too.
                if (callback != failure) callback.addSuppressed(failure);
                throw callback;
            }
            throw failure;
        } finally {
            if (cached != null) SCRATCH.set(cached);
            long nanos = countTime ? System.nanoTime() - start : 0;
            if (timer != null) timer.finish(success);
            if (stats != null) stats.finish(words, extra, switches, recovered, nanos, success);
            if (report != null) {
                report.nanos = nanos;
                report.attempts = words;
                report.retries = extra;
                report.switches = switches;
                report.recoveries = recovered;
            }
        }
    }

    private void checkDeadline(Source stalled, long since, long budget) {
        if (retryClock.getAsLong() - since >= budget) {
            throw new GenerationTimeoutException(stalled, "Retry timeout for " + stalled);
        }
    }

    /**
     * Generates a version four UUID using the appropriate scratch storage.
     *
     * @return a version four UUID
     */
    public UUID uuid() {
        // Keep per-word hardware retry boundaries. Virtual OS reads can reuse the scalar
        // slot instead of opening a native arena per UUID.
        boolean virtual = Thread.currentThread().isVirtual();
        if (source.isHardware() || (source == Source.OS && virtual)) {
            return uuidFromWords(word(true), word(true));
        }

        boolean heap = reader instanceof JdkReader;
        var slot = heap ? JDK_UUID : NATIVE_UUID;
        var cached = virtual ? null : borrow(slot);
        try (Arena arena = !heap && cached == null ? Arena.ofConfined() : null) {
            MemorySegment out;
            if (cached != null) out = cached;
            else if (arena != null) out = arena.allocate(UUID_BYTES, Long.BYTES);
            else out = MemorySegment.ofArray(new byte[UUID_BYTES]);
            try {
                fill(out, true);
                return uuidFromWords(
                        out.get(ValueLayout.JAVA_LONG_UNALIGNED, 0),
                        out.get(ValueLayout.JAVA_LONG_UNALIGNED, Long.BYTES));
            } finally {
                out.fill((byte) 0);
                if (cached != null) slot.set(cached);
            }
        }
    }

    /**
     * Applies the version and variant bits while preserving the other 122 bits.
     *
     * @param high first word
     * @param low second word
     * @return the version 4 UUID
     */
    private static UUID uuidFromWords(long high, long low) {
        return new UUID((high & ~0xf000L) | 0x4000L, (low & 0x3fffffffffffffffL) | Long.MIN_VALUE);
    }

    /**
     * Attempts one word without retries or a paired instruction.
     *
     * @return the word, or empty if the instruction stalled
     */
    public OptionalLong tryWord() {
        var cached = borrow(WORD);
        try (Arena arena = cached == null ? Arena.ofConfined() : null;
             var _ = reader.beginFill()) {
            var out = cached != null ? cached : arena.allocate(JAVA_LONG);
            try {
                return read(source, reader, out, Long.BYTES) == Long.BYTES
                        ? OptionalLong.of(out.get(JAVA_LONG, 0))
                        : OptionalLong.empty();
            } finally {
                out.set(JAVA_LONG, 0, 0L);
            }
        } finally {
            if (cached != null) WORD.set(cached);
        }
    }

    /**
     * Reads one word with bounded retries and optional accounting.
     *
     * @param measure whether to include this request in statistics and events
     * @return the generated word
     */
    public long word(boolean measure) {
        if (reader instanceof JdkReader) {
            // An exact heap word lets the DRBG fill the destination directly.
            var cached = Thread.currentThread().isVirtual() ? null : borrow(JDK_WORD);
            var out = cached != null ? cached : MemorySegment.ofArray(new byte[Long.BYTES]);
            try {
                fill(out, measure);
                return out.get(ValueLayout.JAVA_LONG_UNALIGNED, 0);
            } finally {
                out.fill((byte) 0);
                if (cached != null) JDK_WORD.set(cached);
            }
        }
        var cached = borrow(WORD);
        try (Arena arena = cached == null ? Arena.ofConfined() : null) {
            MemorySegment out = cached != null ? cached : arena.allocate(JAVA_LONG);
            try {
                fill(out, measure);
                return out.get(JAVA_LONG, 0);
            } finally {
                out.set(JAVA_LONG, 0, 0L);
            }
        } finally {
            if (cached != null) WORD.set(cached);
        }
    }

    /**
     * Measures readiness independently of normal generation statistics.
     *
     * @return readiness and timing information
     */
    @SuppressWarnings("java:S3358")
    public HealthReport probe() {
        long start = System.nanoTime();
        int success = 0;
        int failed = 0;
        Optional<Failure> reason = Optional.empty();
        // Borrow the scalar slot only on platform threads. Nested probes need their own word.
        boolean jdk = reader instanceof JdkReader;
        var slot = jdk ? JDK_WORD : WORD;
        var cached = Thread.currentThread().isVirtual() ? null : borrow(slot);
        try (Arena scope = jdk || cached != null ? null : Arena.ofConfined();
             var _ = reader.beginFill()) {
            MemorySegment out;
            if (scope != null) out = scope.allocate(JAVA_LONG);
            else if (cached != null) out = cached;
            else out = MemorySegment.ofArray(new byte[Long.BYTES]);
            try {
                for (int i = 0; i < 16; i++) {
                    if (read(source, reader, out, 8) == 8) success++;
                    else failed++;
                }
            } finally {
                out.fill((byte) 0);
            }
        } catch (RandomGenerationException error) {
            failed++;
            reason = Optional.of(new Failure(FailureStage.HEALTH_PROBE,
                    error.failureReason(), error.failure().diagnostic()));
        } finally {
            if (cached != null) slot.set(cached);
        }
        return new HealthReport(
                source,
                Instant.now(),
                success,
                failed,
                Duration.ofNanos(System.nanoTime() - start),
                reason);
    }

    /**
     * Returns cumulative statistics or the shared disabled snapshot.
     *
     * @return an immutable snapshot
     */
    public RandomStatistics statistics() {
        return counters == null ? Counters.DISABLED : counters.snapshot(source, pair);
    }
}
