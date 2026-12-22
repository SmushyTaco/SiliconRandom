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
import com.smushytaco.siliconrandom.internal.ffm.NativeAccess;
import com.smushytaco.siliconrandom.platform.*;
import com.smushytaco.siliconrandom.report.SelectionAttempt;
import org.jspecify.annotations.Nullable;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.security.Provider;
import java.security.Security;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Process-wide discovery with lazily initialized CPU, OS and JDK backends. Availability indicates a
 * linked backend with the required feature flags. A future read may still fail.
 *
 * <p>CPU, OS and JDK discovery are independent. A first CPU lookup can wait for another
 * CPU lookup, but does not hold up access to the OS or JDK backend. Once published,
 * a backend's factory and status are read together without taking a discovery lock.
 *
 * <p>If a resource loader queries CPU capabilities recursively during the first load, pending
 * instructions report {@link Availability#UNKNOWN} and are unavailable to that nested call.
 * Only the outer discovery publishes a result. A later explicit retry keeps the previous
 * diagnostics visible until it publishes its result.
 */
public final class Discovery {
    private static final class Holder {
        static final Discovery INSTANCE = new Discovery();
    }

    /**
     * Returns the shared discovery cache for this class loader.
     *
     * @return the shared discovery state
     */
    public static Discovery current() {
        return Holder.INSTANCE;
    }

    private final Architecture arch;
    private final OperatingSystem os;
    private final boolean access;
    private final Source cpuSource;
    private final Object osLock = new Object();
    private final Object jdkLock = new Object();
    private final AtomicBoolean discoveringCpu = new AtomicBoolean();
    @SuppressWarnings("java:S3077")
    private volatile @Nullable Binding osBinding;
    @SuppressWarnings("java:S3077")
    private volatile @Nullable Binding jdkBinding;
    @SuppressWarnings("java:S3077")
    private volatile CpuSnapshot cpu;

    /** A source's diagnostics and corresponding reader factory are published together. */
    private record Binding(SourceInfo info, Supplier<Reader> factory) {}

    /** Diagnostics and availability derived from the same discovery result. */
    private record SourceViews(Map<Source, SourceInfo> info, Set<Source> available) {}

    /** CPU discovery owns its views so a retry can replace them together with the bindings. */
    private static final class CpuSnapshot {
        final Map<Source, Binding> bindings;
        final String vendor;
        @SuppressWarnings("OptionalUsedAsFieldOrParameterType")
        final Optional<String> model;
        final boolean loaded;
        final Set<Source> hardware;
        @SuppressWarnings("java:S3077")
        volatile @Nullable SourceViews views;

        CpuSnapshot(Map<Source, Binding> bindings, String vendor, @SuppressWarnings("OptionalUsedAsFieldOrParameterType") Optional<String> model, boolean loaded) {
            this.bindings = Collections.unmodifiableMap(new EnumMap<>(bindings));
            this.vendor = vendor;
            this.model = model;
            this.loaded = loaded;
            var available = EnumSet.noneOf(Source.class);
            this.bindings.forEach((source, binding) -> {
                if (binding.info.available()) available.add(source);
            });
            hardware = Collections.unmodifiableSet(available);
        }

        Binding binding(Source source) {
            var result = bindings.get(source);
            if (result != null) return result;
            // Only a recursive call from the loader can observe an unresolved instruction.
            var pending = new SourceInfo(
                    source, source.type(), Availability.UNKNOWN, Backend.FFM, 64,
                    Optional.of("CPU discovery in progress"));
            return new Binding(pending, new Rejected(pending,
                    new SelectionAttempt(source, pending.availability(), pending.diagnostic()), null));
        }
    }

    @SuppressWarnings("java:S3358")
    private Discovery() {
        arch =
                switch (System.getProperty("os.arch").toLowerCase(Locale.ROOT)) {
                    case "x86_64", "amd64" -> Architecture.X86_64;
                    case "aarch64", "arm64" -> Architecture.AARCH64;
                    case "i386", "i686", "x86" -> Architecture.X86;
                    case "arm", "arm32" -> Architecture.ARM;
                    case "riscv64" -> Architecture.RISCV64;
                    default -> Architecture.UNKNOWN;
                };
        String system = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        os =
                system.startsWith("windows")
                        ? OperatingSystem.WINDOWS
                        : system.startsWith("mac") || system.startsWith("darwin")
                                ? OperatingSystem.MACOS
                                : system.equals("linux")
                                        ? OperatingSystem.LINUX
                                        : system.equals("freebsd")
                                                ? OperatingSystem.FREEBSD
                                                : OperatingSystem.OTHER;
        access = Discovery.class.getModule().isNativeAccessEnabled();
        cpuSource = arch == Architecture.AARCH64 ? Source.RNDR : Source.RDRAND;
        var initial = new EnumMap<Source, Binding>(Source.class);
        for (Source s : Source.values()) {
            if (s == Source.JDK) continue;
            Binding rejected;
            boolean x86Instruction = s == Source.RDRAND || s == Source.RDSEED;
            if ((arch != Architecture.X86_64 && arch != Architecture.AARCH64)
                    || (s.isHardware() && x86Instruction != (arch == Architecture.X86_64)))
                rejected = reject(s, Availability.UNSUPPORTED_ARCHITECTURE, arch.name());
            else if (os == OperatingSystem.OTHER)
                rejected = reject(s, Availability.UNSUPPORTED_OS, os.name());
            else if (!access)
                rejected = reject(
                        s,
                        Availability.NATIVE_ACCESS_DISABLED,
                        "Enable native access for "
                                + Optional.ofNullable(Discovery.class.getModule().getName())
                                        .orElse("ALL-UNNAMED"));
            else continue;
            if (s == Source.OS) osBinding = rejected;
            else initial.put(s, rejected);
        }
        cpu = new CpuSnapshot(initial, "Unknown", Optional.empty(), false);
    }

    private Binding binding(Source source) {
        return switch (source) {
            case OS -> osBinding();
            case JDK -> jdkBinding();
            default -> cpuSnapshot(source).binding(source);
        };
    }

    @SuppressWarnings({"java:S1191", "DataFlowIssue"})
    private Binding jdkBinding() {
        var cached = jdkBinding;
        if (cached != null) return cached;
        synchronized (jdkLock) {
            if (jdkBinding == null) {
                Provider sun = Security.getProvider("SUN");
                jdkBinding = sun == null || sun.getService("SecureRandom", "DRBG") == null
                        ? reject(Source.JDK, Availability.PROBE_FAILED, "SUN DRBG unavailable")
                        : ready(Source.JDK, JdkReader::open);
            }
            return jdkBinding;
        }
    }

    @SuppressWarnings("DataFlowIssue")
    private Binding osBinding() {
        var cached = osBinding;
        if (cached != null) return cached;
        synchronized (osLock) {
            if (osBinding == null) {
                try {
                    osBinding = ready(Source.OS, NativeAccess.os(os));
                } catch (RuntimeException | LinkageError e) {
                    osBinding = reject(Source.OS, Availability.NATIVE_LIBRARY_MISSING, e.toString());
                }
            }
            return osBinding;
        }
    }

    private CpuSnapshot cpuSnapshot(Source source) {
        var current = cpu;
        if (current.bindings.containsKey(source)) return current;
        synchronized (this) {
            // Competing first callers wait here. A recursive request sees the pending snapshot.
            current = cpu;
            if (!current.bindings.containsKey(source)) discoverCpu(current);
            return cpu;
        }
    }

    /** Recheck identity after claiming discovery so an obsolete retry cannot replace a newer result. */
    private boolean discoverCpu(CpuSnapshot previous) {
        if (!discoveringCpu.compareAndSet(false, true)) return false;
        try {
            if (cpu != previous) return false;
            var result = loadCpu(previous);
            cpu = result;
            return result.loaded;
        } finally {
            discoveringCpu.set(false);
        }
    }

    private static boolean acceptsCpuResult(Map<Source, Binding> bindings, Source source) {
        if (!source.isHardware()) return false;
        var prior = bindings.get(source);
        return prior == null || prior.info.availability() == Availability.NATIVE_IO_FAILED;
    }

    private CpuSnapshot loadCpu(CpuSnapshot previous) {
        var bindings = new EnumMap<Source, Binding>(Source.class);
        bindings.putAll(previous.bindings);
        NativeAccess.Cpu nativeCpu;
        try {
            nativeCpu = NativeAccess.cpu(os, arch);
        } catch (Throwable failure) {
            if (failure instanceof Error error && !(error instanceof LinkageError)) throw error;
            IOException cause = failure instanceof IOException io ? io : null;
            var status =
                    switch (failure) {
                        case IOException io when NativeAccess.integrityFailure(io) ->
                                Availability.NATIVE_INTEGRITY_FAILED;
                        case FileNotFoundException _ -> Availability.NATIVE_LIBRARY_MISSING;
                        case IOException _ -> Availability.NATIVE_IO_FAILED;
                        default -> Availability.NATIVE_LIBRARY_MISSING;
                    };
            String diagnostic = failure.toString();
            for (Source s : Source.values()) {
                if (acceptsCpuResult(bindings, s))
                    bindings.put(s, reject(s, status, diagnostic, cause));
            }
            return new CpuSnapshot(bindings, previous.vendor, previous.model, false);
        }
        for (Source s : Source.values()) {
            if (!acceptsCpuResult(bindings, s)) continue;
            bindings.put(s, nativeCpu.supports(s)
                    ? ready(s, nativeCpu.reader(s))
                    : reject(s, Availability.UNSUPPORTED_CPU, "Instruction not advertised by CPU or OS"));
        }
        return new CpuSnapshot(
                bindings,
                nativeCpu.vendor().isEmpty() ? "Unknown" : nativeCpu.vendor(),
                nativeCpu.model().isEmpty() ? Optional.empty() : Optional.of(nativeCpu.model()),
                true);
    }

    /**
     * Retries CPU helper discovery after a cached {@link Availability#NATIVE_IO_FAILED} result.
     * Call this after repairing a temporary storage or resource I/O problem. An unset, blank or
     * invalid {@code java.io.tmpdir} is an I/O failure. Each retry reads the property again.
     * The retry repeats verification, extraction, linking and feature detection. It does not initiate first
     * discovery, replace a loaded helper or retry integrity, platform or access failures.
     *
     * <p>Only one retry runs at a time. Until its result is published, readers can still see the
     * previous diagnostics. Existing generators retain their selected readers and reports. Create
     * a new generator to use newly available instructions. A loaded helper does not imply that a
     * particular instruction is supported. Check {@link #hardwareSources()} for available sources.
     *
     * @return true if this call loaded the helper, or false if the retry failed, was ineligible
     *     or another retry was in progress
     */
    public boolean retryCpuDiscovery() {
        var previous = cpu;
        var prior = previous.bindings.get(cpuSource);
        return !previous.loaded
                && prior != null
                && prior.info.availability() == Availability.NATIVE_IO_FAILED
                && discoverCpu(previous);
    }

    private static Binding reject(Source s, Availability status, String reason) {
        return reject(s, status, reason, null);
    }

    private static Binding reject(
            Source s, Availability status, String reason, @Nullable IOException cause) {
        Backend backend = s == Source.JDK ? Backend.JCA : Backend.FFM;
        int wordSize = s.isHardware() ? 64 : 0;
        var info = new SourceInfo(s, s.type(), status, backend, wordSize, Optional.of(reason));
        var diagnostic = Optional.of(s + ": " + reason);
        var notice = new SourceInfo(s, s.type(), status, backend, wordSize, diagnostic);
        return new Binding(info, new Rejected(notice, new SelectionAttempt(s, status, diagnostic), cause));
    }

    private static Binding ready(Source s, Reader reader) {
        return ready(s, () -> reader);
    }

    private static Binding ready(Source s, Supplier<Reader> factory) {
        return new Binding(
                new SourceInfo(
                        s, s.type(), Availability.AVAILABLE,
                        s == Source.JDK ? Backend.JCA : Backend.FFM,
                        s.isHardware() ? 64 : 0, Optional.empty()),
                factory);
    }

    /**
     * Opens a reader from the cached binding.
     *
     * @param source affected randomness source
     * @return the reader for the requested source
     */
    public Reader reader(Source source) {
        return factory(source).get();
    }

    /**
     * Reader creation always runs outside the discovery locks.
     *
     * @param source affected randomness source
     * @return the cached backend factory
     */
    public Supplier<Reader> factory(Source source) {
        return binding(source).factory;
    }

    /**
     * An immutable rejection can be reported without capturing a stack trace. A strict request
     * or a failed selection gets a fresh exception with the original I/O cause.
     */
    record Rejected(SourceInfo info, SelectionAttempt attempt, @Nullable IOException cause)
            implements Supplier<Reader> {
        @Override
        public Reader get() {
            throw exception();
        }

        SourceUnavailableException exception() {
            Source source = info.source();
            String message = info.diagnostic().orElseThrow();
            SourceUnavailableException error = switch (info.availability()) {
                case NATIVE_ACCESS_DISABLED -> new NativeAccessException(source, message);
                case UNSUPPORTED_ARCHITECTURE -> new UnsupportedArchitectureException(source, message);
                case UNSUPPORTED_CPU -> new UnsupportedInstructionException(source, message);
                case UNSUPPORTED_OS -> new UnsupportedOperatingSystemException(source, message);
                case NATIVE_LIBRARY_MISSING, NATIVE_IO_FAILED ->
                        new NativeLibraryLoadException(source, message);
                case NATIVE_INTEGRITY_FAILED -> new NativeLibraryIntegrityException(source, message);
                default -> new SourceUnavailableException(source, message);
            };
            if (cause != null) error.initCause(cause);
            return error;
        }
    }

    /**
     * Returns the JVM architecture.
     *
     * @return JVM architecture
     */
    public Architecture architecture() {
        return arch;
    }

    /**
     * Returns the host system.
     *
     * @return host system
     */
    public OperatingSystem operatingSystem() {
        return os;
    }

    /**
     * Returns the CPUID vendor or Unknown.
     *
     * @return CPUID vendor or Unknown
     */
    public String cpuVendor() {
        return cpuSnapshot(cpuSource).vendor;
    }

    /**
     * Returns the CPUID model when exposed.
     *
     * @return CPUID model when exposed
     */
    public Optional<String> cpuModel() {
        return cpuSnapshot(cpuSource).model;
    }

    /**
     * Returns whether the core module is permitted to make native calls.
     *
     * @return whether the core module is permitted to make native calls
     */
    public boolean nativeAccessEnabled() {
        return access;
    }

    /**
     * Returns whether the CPU helper was loaded. A recursive query during the initial
     * resource lookup returns false without starting another load.
     *
     * @return whether the CPU helper was loaded
     */
    public boolean nativeLibraryLoaded() {
        return cpuSnapshot(cpuSource).loaded;
    }

    /**
     * Returns whether a reader was linked.
     *
     * @param source source to inspect
     * @return whether a reader was linked
     */
    public boolean available(Source source) {
        return binding(source).info.available();
    }

    /**
     * Returns an immutable snapshot of all available sources. A later CPU discovery retry
     * leaves previously returned snapshots unchanged.
     *
     * @return available sources
     */
    public Set<Source> availableSources() {
        return sourceViews().available;
    }

    /**
     * Returns an immutable snapshot of available instruction sources without initializing
     * the OS or JDK backend.
     *
     * @return available instruction sources
     */
    public Set<Source> hardwareSources() {
        return cpuSnapshot(cpuSource).hardware;
    }

    /** Resolve OS and JDK only for queries that need them, without adding a lock around discovery. */
    private SourceViews sourceViews() {
        var current = cpuSnapshot(cpuSource);
        var cached = current.views;
        if (cached != null) return cached;

        var snapshot = new EnumMap<Source, SourceInfo>(Source.class);
        var available = EnumSet.noneOf(Source.class);
        for (Source source : Source.values()) {
            var item = source.isHardware() ? current.binding(source).info : info(source);
            snapshot.put(source, item);
            if (item.available()) available.add(source);
        }
        var views = new SourceViews(
                Collections.unmodifiableMap(snapshot), Collections.unmodifiableSet(available));
        // Concurrent first readers may publish equivalent views.
        // Never cache UNKNOWN results from recursive discovery.
        if (current.bindings.containsKey(cpuSource)) current.views = views;
        return views;
    }

    /**
     * Returns readiness and diagnostic details.
     *
     * @param source source to inspect
     * @return readiness and diagnostic details
     */
    public SourceInfo info(Source source) {
        return binding(source).info;
    }

    /**
     * Returns an immutable snapshot of all supported and unsupported sources.
     *
     * @return all supported and unsupported sources
     */
    public Map<Source, SourceInfo> sources() {
        return sourceViews().info;
    }

    /**
     * Returns the first available instruction in default preference order.
     *
     * @return first available instruction in default preference order
     */
    public Optional<Source> preferredHardwareSource() {
        var current = cpuSnapshot(cpuSource);
        for (var source : RandomConfig.hardwareOnly().sources())
            if (current.binding(source).info.available()) return Optional.of(source);
        return Optional.empty();
    }
}
