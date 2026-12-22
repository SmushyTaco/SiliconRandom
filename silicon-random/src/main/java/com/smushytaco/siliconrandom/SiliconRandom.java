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

import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.SiliconRandomException;
import com.smushytaco.siliconrandom.internal.Discovery;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.internal.SourceSelector;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.SourceInfo;
import com.smushytaco.siliconrandom.report.*;
import org.jspecify.annotations.Nullable;

import java.lang.foreign.MemorySegment;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ReadOnlyBufferException;
import java.time.Duration;
import java.util.*;
import java.util.function.Function;
import java.util.random.RandomGenerator;

/**
 * A thread-safe generator. Automatic and hardware-only selection can temporarily use the paired CPU
 * instruction when fresh entropy stalls. Explicit source lists are fixed after selection unless
 * dynamic fallback is enabled. On a generation exception, discard the destination as a prefix may
 * already have been modified. Bounded methods follow the inclusive origin, exclusive bound
 * convention of {@link RandomGenerator}. This API exposes the underlying source directly and makes
 * no security certification claim.
 */
public final class SiliconRandom implements RandomGenerator {
    private final RandomConfig config;
    private final SelectionReport report;
    private final Engine engine;

    /** Supplies controlled backend factories to tests and benchmarks in this package. */
    static SiliconRandom select(
            RandomConfig config, RandomListener listener, Function<Source, Reader> readers) {
        return SourceSelector.select(
                config, listener, source -> () -> readers.apply(source), SiliconRandom::new);
    }

    private SiliconRandom(RandomConfig config, SelectionReport report, Engine engine) {
        this.config = config;
        this.report = report;
        this.engine = engine;
    }

    /**
     * Returns the first usable source in {@link RandomConfig#defaults()} order. Prefers RDSEED and
     * RNDRRS. Temporary stalls can switch to the paired CPU instruction. Use {@link
     * #freshEntropy()} to require RDSEED or RNDRRS throughout.
     *
     * @return the first usable source in {@link RandomConfig#defaults()} order
     */
    public static SiliconRandom auto() {
        return create(RandomConfig.defaults());
    }

    /**
     * Returns a CPU-only generator with paired fallback and recovery on temporary stalls.
     *
     * @return a CPU-only generator with paired fallback and recovery on temporary stalls
     */
    public static SiliconRandom hardware() {
        return create(RandomConfig.hardwareOnly());
    }

    /**
     * Returns an RDSEED or RNDRRS generator.
     *
     * @return an RDSEED or RNDRRS generator
     */
    public static SiliconRandom freshEntropy() {
        return create(RandomConfig.freshEntropyOnly());
    }

    /**
     * Returns a generator for bulk output, trying RDRAND, RNDR, OS and JDK in order. Skips RDSEED
     * and RNDRRS. Actual throughput depends on the platform.
     *
     * @return a generator for bulk output, trying RDRAND, RNDR, OS and JDK in order
     */
    public static SiliconRandom fast() {
        return create(RandomConfig.fast());
    }

    /**
     * Returns a native operating system generator.
     *
     * @return a native operating system generator
     */
    public static SiliconRandom os() {
        return require(Source.OS);
    }

    /**
     * Returns a generator with its own SUN DRBG. Concurrent callers can share the generator.
     * Scalar draws such as {@link #nextLong()} use a wiped heap buffer and require no native
     * scratch word. Platform threads reuse the buffer between calls. Virtual threads and
     * nested draws use separate temporary storage.
     *
     * @return a generator backed by the SUN DRBG
     */
    public static SiliconRandom jdk() {
        return require(Source.JDK);
    }

    /**
     * Returns a generator pinned to the requested source.
     *
     * @param source only permitted source
     * @return generator pinned to the requested source
     * @throws SiliconRandomException if the source cannot be used
     */
    public static SiliconRandom require(Source source) {
        return create(RandomConfig.pinned(source));
    }

    /**
     * Returns the first usable generator.
     *
     * @param first first candidate
     * @param alternatives remaining candidates in order
     * @return first usable generator
     */
    public static SiliconRandom prefer(Source first, Source... alternatives) {
        return builder().sources(first, alternatives).build();
    }

    /**
     * Selects a new generator using the supplied immutable configuration. Each call runs
     * the configured startup checks and creates independent recovery state and statistics.
     *
     * @param configuration validated settings
     * @return generator selected using the supplied configuration
     */
    public static SiliconRandom create(RandomConfig configuration) {
        return SourceSelector.select(
                Objects.requireNonNull(configuration),
                Engine.QUIET,
                Discovery.current()::factory,
                SiliconRandom::new);
    }

    /**
     * Returns a builder with default settings.
     *
     * @return a builder with default settings
     */
    public static Builder builder() {
        return RandomConfig.defaults().toBuilder();
    }

    /**
     * Returns the shared discovery service. After a transient CPU helper I/O failure, use
     * {@link Capabilities#retryCpuDiscovery()} to retry discovery for future selections.
     *
     * @return shared capabilities for this copy of the library
     */
    public static Capabilities capabilities() {
        return Capabilities.current();
    }

    /**
     * Returns whether the source can be used.
     *
     * @param source candidate to query
     * @return whether the source can be used
     */
    @SuppressWarnings("unused")
    public static boolean supports(Source source) {
        return source.isAvailable();
    }

    /**
     * Returns usable sources before sampling.
     *
     * @return usable sources before sampling
     */
    public static Set<Source> availableSources() {
        return capabilities().availableSources();
    }

    /**
     * Tries only the requested source. A known discovery rejection returns empty without
     * constructing an exception. An available source still undergoes normal creation and
     * startup sampling, either of which can fail. Use {@link #require(Source)} for diagnostics.
     *
     * @param source only permitted source
     * @return the requested generator or empty on selection failure
     */
    public static Optional<SiliconRandom> tryCreate(Source source) {
        try {
            if (!source.isAvailable()) return Optional.empty();
            return Optional.of(require(source));
        } catch (SiliconRandomException _) {
            return Optional.empty();
        }
    }

    /**
     * Returns the source selected at startup, unchanged by temporary fallback.
     *
     * @return the source selected at startup, unchanged by temporary fallback
     */
    public Source source() {
        return report.selectedSource();
    }

    /**
     * Returns the source this generator tries to return to after a temporary stall.
     *
     * @return the source this generator tries to return to after a temporary stall
     */
    public Source preferredSource() {
        return engine.preferredSource();
    }

    /**
     * Returns the last active instruction or startup source, a snapshot shared by all callers.
     *
     * @return the last active instruction or startup source, a snapshot shared by all callers
     */
    public Source activeSource() {
        return engine.activeSource();
    }

    /**
     * Returns an immutable set of sources that supplied completed requests, excluding probes.
     *
     * @return an immutable set of sources that supplied completed requests, excluding probes
     */
    public Set<Source> sourcesUsed() {
        return engine.sourcesUsed();
    }

    /**
     * Returns the generation mechanism selected at startup.
     *
     * @return the generation mechanism selected at startup
     */
    public SourceType sourceType() {
        return source().type();
    }

    /**
     * Returns details of the source selected at startup.
     *
     * @return details of the source selected at startup
     */
    public SourceInfo sourceInfo() {
        return source().info();
    }

    /**
     * Returns the immutable configuration of this generator.
     *
     * @return immutable instance configuration
     */
    public RandomConfig configuration() {
        return config;
    }

    /**
     * Returns the diagnostic report from source selection.
     *
     * @return creation-time diagnostic report
     */
    public SelectionReport selectionReport() {
        return report;
    }

    /**
     * Returns whether the instruction is invoked directly.
     *
     * @return whether the instruction is invoked directly
     */
    public boolean isHardwareBacked() {
        return source().isHardware();
    }

    /**
     * Returns whether startup selection rejected an earlier choice.
     *
     * @return whether startup selection rejected an earlier choice
     */
    public boolean usedFallback() {
        return report.usedFallback();
    }

    /**
     * Returns current counters, zero when disabled.
     *
     * @return current counters, zero when disabled
     */
    public RandomStatistics statistics() {
        return engine.statistics();
    }

    /**
     * Samples the preferred source up to sixteen times without changing generation statistics
     * or fallback state. A backend error stops the probe and yields {@link HealthStatus#FAILED}
     * even after successful reads. Temporary misses mixed with successful reads yield
     * {@link HealthStatus#DEGRADED}. If every read misses, the result is {@link HealthStatus#FAILED}.
     *
     * <p>Each probe uses one word of temporary storage, on the heap for JDK reads and in
     * native memory for OS and CPU reads. The word is cleared on exit, including after a
     * failed read. Platform threads can reuse an idle scalar buffer. Nested probes and
     * virtual threads use independent temporary storage.
     *
     * @return actual read counts, status, timing and any failure diagnostic
     */
    public HealthReport probe() {
        return engine.probe();
    }

    /**
     * Fills the array and reports exactly which sources contributed to this call, even when other
     * threads share the generator. Does not require statistics.
     *
     * @param destination array to fill
     * @return immutable source set, empty for a zero-length request
     */
    public Set<Source> nextBytesWithSources(byte[] destination) {
        long alternate = engine.fillArray(destination);
        return engine.contributors(alternate < destination.length, alternate > 0);
    }

    /**
     * Fills a byte array and measures this request independently of cumulative statistics.
     *
     * @param destination writable array
     * @return source totals, transitions, attempts, retries and elapsed time
     */
    public GenerationReport generate(byte[] destination) {
        return engine.generate(destination, 0, destination.length);
    }

    /**
     * Fills an array region and measures only the requested bytes. A valid empty range
     * returns a zero-byte report without reading the source.
     *
     * @param destination writable array
     * @param offset first byte to fill
     * @param length number of bytes to fill
     * @return measurements for this request
     * @throws IndexOutOfBoundsException if the range is outside the array
     */
    public GenerationReport generate(byte[] destination, int offset, int length) {
        return engine.generate(destination, offset, length);
    }

    /**
     * Fills the buffer's remaining bytes and advances its position to the limit on success.
     * The report covers only the filled range, including when the buffer is a slice.
     * A failed fill leaves the position unchanged but may have written a prefix.
     *
     * @param destination writable buffer
     * @return measurements for this request
     * @throws ReadOnlyBufferException if the buffer is read-only, even when empty
     */
    public GenerationReport generate(ByteBuffer destination) {
        if (destination.isReadOnly()) throw new ReadOnlyBufferException();
        var result =
                destination.hasArray()
                        ? generate(
                                destination.array(),
                                destination.arrayOffset() + destination.position(),
                                destination.remaining())
                        : generate(MemorySegment.ofBuffer(destination));
        destination.position(destination.limit());
        return result;
    }

    /**
     * Fills a segment and measures this request. Use a slice to limit the region.
     * An empty segment is validated and returns a zero report without reading the source.
     *
     * @param destination live writable segment accessible to this thread
     * @return measurements for this request
     * @throws IllegalArgumentException if the segment is read-only
     * @throws IllegalStateException if the segment is closed
     * @throws WrongThreadException if the calling thread cannot access the segment
     */
    public GenerationReport generate(MemorySegment destination) {
        return engine.generate(destination);
    }

    /**
     * Returns a uniformly sampled byte.
     *
     * @return a uniformly sampled byte
     */
    public byte nextByte() {
        return (byte) nextLong();
    }

    /**
     * Returns a uniformly sampled short.
     *
     * @return a uniformly sampled short
     */
    public short nextShort() {
        return (short) nextLong();
    }

    /**
     * Returns a UTF-16 code unit, possibly a surrogate.
     *
     * @return a UTF-16 code unit, possibly a surrogate
     */
    @SuppressWarnings("unused")
    public char nextChar() {
        return (char) nextLong();
    }

    /**
     * Returns a value in [0, 255].
     *
     * @return a value in [0, 255]
     */
    public int nextUnsignedByte() {
        return Byte.toUnsignedInt(nextByte());
    }

    /**
     * Returns a value in [0, 65535].
     *
     * @return a value in [0, 65535]
     */
    public int nextUnsignedShort() {
        return Short.toUnsignedInt(nextShort());
    }

    /**
     * Returns an unsigned 32-bit value.
     *
     * @return an unsigned 32-bit value
     */
    public long nextUnsignedInt() {
        return Integer.toUnsignedLong(nextInt());
    }

    /**
     * Generates a 64-bit word.
     *
     * @return a random value across the full signed long range
     */
    @Override
    public long nextLong() {
        return engine.word(true);
    }

    /**
     * Fills the entire array with random bytes. Native backends copy completed batches from
     * bounded temporary storage directly into this array. The JDK backend passes the array
     * directly to its provider. Discard the destination if a read fails.
     *
     * @param destination array to fill
     */
    @Override
    public void nextBytes(byte[] destination) {
        engine.fillArray(destination);
    }

    /**
     * Returns a new array filled from this generator. If filling fails, the abandoned array
     * is cleared before the exception propagates.
     *
     * @param length nonnegative number of bytes
     * @return a new array filled from this generator
     */
    public byte[] bytes(int length) {
        if (length < 0) throw new IllegalArgumentException("Negative length");
        var data = new byte[length];
        boolean complete = false;
        try {
            nextBytes(data);
            complete = true;
            return data;
        } finally {
            if (!complete) Arrays.fill(data, (byte) 0);
        }
    }

    /**
     * Fills the requested region without writing beyond it. The JDK backend copies partial
     * ranges in bounded blocks and clears the temporary arrays even if generation fails.
     *
     * @param destination writable array
     * @param offset first byte to change
     * @param length number of bytes to fill
     * @throws IndexOutOfBoundsException if the range is outside the array
     */
    public void nextBytes(byte[] destination, int offset, int length) {
        engine.fillArray(destination, offset, length);
    }

    /**
     * Fills the remaining bytes and advances to the limit on success. For a writable
     * array-backed buffer, the fill uses the corresponding range of its backing array.
     * A failed fill leaves the position unchanged but may have written a prefix.
     *
     * @param destination writable heap or direct buffer
     * @throws ReadOnlyBufferException if the buffer is read-only, even when empty
     */
    public void nextBytes(ByteBuffer destination) {
        if (destination.isReadOnly()) throw new ReadOnlyBufferException();
        if (destination.hasArray()) {
            nextBytes(
                    destination.array(),
                    destination.arrayOffset() + destination.position(),
                    destination.remaining());
        } else {
            nextBytes(MemorySegment.ofBuffer(destination));
        }
        destination.position(destination.limit());
    }

    /**
     * Fills the segment. An empty segment is validated without reading the source.
     *
     * @param destination live, accessible, writable segment to fill
     * @throws IllegalArgumentException if the segment is read-only
     * @throws IllegalStateException if the segment is closed
     * @throws WrongThreadException if the calling thread cannot access the segment
     */
    public void nextBytes(MemorySegment destination) {
        engine.fill(destination, true);
    }

    /**
     * Fills only the requested region. A zero-length region is still validated.
     *
     * @param destination live writable segment accessible to this thread
     * @param offset first byte
     * @param length number of bytes
     * @throws IndexOutOfBoundsException if the requested region is out of bounds
     * @throws IllegalArgumentException if the segment is read-only
     * @throws IllegalStateException if the segment is closed
     * @throws WrongThreadException if the calling thread cannot access the segment
     */
    public void nextBytes(MemorySegment destination, long offset, long length) {
        nextBytes(destination.asSlice(offset, length));
    }

    /**
     * Returns a version 4 UUID with the standard variant. Each successful call draws 16 bytes.
     * The JDK backend and platform-thread OS backend use one generation request. Hardware
     * sources and virtual-thread OS calls use two independently measured eight-byte requests.
     *
     * @return a version 4 UUID with the standard variant
     */
    public UUID nextUUID() {
        return engine.uuid();
    }

    /**
     * Returns a uniform nonnegative integer below two raised to the requested power.
     *
     * @param bitLength maximum number of bits, possibly zero
     * @return a uniform nonnegative integer below two raised to the requested power
     */
    public BigInteger nextBigInteger(int bitLength) {
        if (bitLength < 0) throw new IllegalArgumentException("Negative bit length");
        if (bitLength == 0) return BigInteger.ZERO;
        return sampleInteger(new byte[Math.ceilDiv(bitLength, Byte.SIZE)], bitLength);
    }

    /**
     * Draws one candidate and clears its bytes before a retry, return or exception.
     *
     * @param data exact-sized temporary array owned by the current call
     * @param bitLength positive number of random bits to retain
     * @return a nonnegative integer with at most the requested number of bits
     */
    private BigInteger sampleInteger(byte[] data, int bitLength) {
        try {
            nextBytes(data);
            data[0] &= (byte) (255 >>> ((-bitLength) & 7));
            return new BigInteger(1, data);
        } finally {
            Arrays.fill(data, (byte) 0);
        }
    }

    /**
     * Returns a uniform integer in {@code [0, bound)}. A bound of one returns zero without
     * reading the source. For larger bounds, the call reuses one temporary byte array
     * across rejected candidates and clears it after each draw, including failed draws.
     *
     * @param bound positive exclusive upper bound
     * @return a uniform integer in {@code [0, bound)}
     * @throws IllegalArgumentException if the bound is not positive
     */
    public BigInteger nextBigInteger(BigInteger bound) {
        if (bound.signum() <= 0) throw new IllegalArgumentException("Nonpositive bound");
        // Only a positive power of two needs one fewer bit for its largest valid value.
        int bits = bound.bitLength() - (bound.bitCount() == 1 ? 1 : 0);
        if (bits == 0) return BigInteger.ZERO;
        byte[] data = new byte[Math.ceilDiv(bits, Byte.SIZE)];
        BigInteger value;
        do {
            value = sampleInteger(data, bits);
        } while (value.compareTo(bound) >= 0);
        return value;
    }

    /**
     * Returns a uniform integer in {@code [origin, bound)}.
     *
     * @param origin inclusive lower bound
     * @param bound exclusive upper bound above origin
     * @return a uniform integer in the interval
     * @throws IllegalArgumentException if the bound is less than or equal to the origin
     */
    public BigInteger nextBigInteger(BigInteger origin, BigInteger bound) {
        return nextBigInteger(bound.subtract(origin)).add(origin);
    }

    /** Mutable, single-threaded builder. Instances created by it share no mutable configuration. */
    public static final class Builder {
        private List<Source> order;
        private int retries;
        private RetryStrategy strategy;
        private Duration timeout;
        private boolean stats;
        private StartupCheck startup;
        private RecoveryPolicy recovery;
        private boolean dynamicDefault;
        private @Nullable Boolean dynamicOverride;
        private RandomListener callbacks = Engine.QUIET;

        /**
         * Copies a configuration into a mutable builder without a listener.
         *
         * @param config settings to copy
         */
        public Builder(RandomConfig config) {
            order = config.sources();
            retries = config.maxRetries();
            strategy = config.retryStrategy();
            timeout = config.retryTimeout();
            stats = config.statisticsEnabled();
            startup = config.startupCheck();
            recovery = config.recoveryPolicy();
            dynamicDefault = config.dynamicFallback();
        }

        /**
         * Sets the exact source preference order.
         *
         * @param first preferred source
         * @param alternatives other allowed sources
         * @return this builder
         */
        public Builder sources(Source first, Source... alternatives) {
            var ordered = new ArrayList<Source>();
            ordered.add(first);
            Collections.addAll(ordered, alternatives);
            return sources(ordered);
        }

        /**
         * Sets the exact source preference order.
         *
         * @param sources ordered nonempty candidate list
         * @return this builder
         */
        public Builder sources(List<Source> sources) {
            order = List.copyOf(sources);
            dynamicDefault = false;
            return this;
        }

        /**
         * Returns this builder restricted to hardware, preferring RDSEED and RNDRRS.
         *
         * @return this builder restricted to hardware, preferring RDSEED and RNDRRS
         */
        public Builder hardwareOnly() {
            order = RandomConfig.hardwareOnly().sources();
            dynamicDefault = true;
            return this;
        }

        /**
         * Returns this builder restricted to seed instructions.
         *
         * @return this builder restricted to seed instructions
         */
        public Builder freshEntropyOnly() {
            return sources(RandomConfig.freshEntropyOnly().sources());
        }

        /**
         * Returns this builder with the source order from {@link RandomConfig#fast()}.
         *
         * @return this builder with the source order from {@link RandomConfig#fast()}
         */
        public Builder fast() {
            return sources(RandomConfig.fast().sources());
        }

        /**
         * Overrides the selected policy's default. A temporary switch requires both instructions in
         * the list with RDSEED before RDRAND or RNDRRS before RNDR. No sources are added.
         *
         * @param value whether to allow temporary CPU fallback and recovery
         * @return this builder
         */
        public Builder dynamicFallback(boolean value) {
            dynamicOverride = value;
            return this;
        }

        /**
         * Limits retry rounds during each uninterrupted stall. A round can include both
         * instructions and an immediate preferred-source recheck.
         *
         * @param value maximum consecutive retries without progress
         * @return this builder
         */
        public Builder maxRetries(int value) {
            retries = value;
            return this;
        }

        /**
         * Sets the time budget for a stall, including retry and transition callbacks after
         * detection. A callback already running is never interrupted.
         *
         * @param value positive retry deadline
         * @return this builder
         */
        public Builder retryTimeout(Duration value) {
            timeout = value;
            return this;
        }

        /**
         * Sets how the calling thread waits between attempts.
         *
         * @param value waiting policy
         * @return this builder
         */
        public Builder retryStrategy(RetryStrategy value) {
            strategy = value;
            return this;
        }

        /**
         * Enables or disables cumulative counters. Disabled generators allocate no cumulative
         * counters and can still produce per-request reports.
         *
         * @param value enable statistics
         * @return this builder
         */
        public Builder statistics(boolean value) {
            stats = value;
            return this;
        }

        /**
         * Selects the basic startup check or skips probing.
         *
         * @param value sample before selection
         * @return this builder
         */
        public Builder probeOnCreation(boolean value) {
            return startupCheck(value ? StartupCheck.BASIC : StartupCheck.NONE);
        }

        /**
         * Chooses how to check each source before selection.
         *
         * @param value check to perform before accepting a candidate
         * @return this builder
         */
        public Builder startupCheck(StartupCheck value) {
            startup = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Configures when to retry a stalled instruction.
         *
         * @param value recovery spacing for dynamic CPU fallback
         * @return this builder
         */
        public Builder recoveryPolicy(RecoveryPolicy value) {
            recovery = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Registers the listener for this generator.
         *
         * @param value synchronous listener
         * @return this builder
         */
        public Builder listener(RandomListener value) {
            callbacks = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Returns a validated snapshot excluding callbacks.
         *
         * @return a validated snapshot excluding callbacks
         */
        public RandomConfig configuration() {
            return new RandomConfig(
                    order,
                    retries,
                    strategy,
                    timeout,
                    stats,
                    startup,
                    dynamicOverride != null ? dynamicOverride : dynamicDefault,
                    recovery);
        }

        /**
         * Returns a newly selected generator.
         *
         * @return a newly selected generator
         * @throws SiliconRandomException if no permitted source works
         */
        public SiliconRandom build() {
            return SourceSelector.select(
                    configuration(), callbacks, Discovery.current()::factory, SiliconRandom::new);
        }
    }
}
