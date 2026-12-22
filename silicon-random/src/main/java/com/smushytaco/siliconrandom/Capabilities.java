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

import com.smushytaco.siliconrandom.internal.Discovery;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.OperatingSystem;
import com.smushytaco.siliconrandom.platform.SourceInfo;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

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
public final class Capabilities {
    private static final class Holder {
        static final Capabilities INSTANCE = new Capabilities();
    }

    static Capabilities current() {
        return Holder.INSTANCE;
    }

    private final Discovery discovery = Discovery.current();

    private Capabilities() {}

    /**
     * Retries CPU discovery after a cached {@link Availability#NATIVE_IO_FAILED} result or
     * an inconclusive Windows ARM64 instruction probe ({@link Availability#DISCOVERY_FAILED}).
     * Call this after correcting the underlying I/O, process or processor coverage problem.
     * Each attempt rereads {@code java.io.tmpdir} and repeats verification, extraction, linking
     * and feature detection. It cannot initiate first discovery, replace a loaded helper or
     * retry integrity failures, denied native access or confirmed unsupported instructions.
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
        return discovery.retryCpuDiscovery();
    }

    /**
     * Returns the JVM architecture.
     *
     * @return JVM architecture
     */
    public Architecture architecture() {
        return discovery.architecture();
    }

    /**
     * Returns the host system.
     *
     * @return host system
     */
    public OperatingSystem operatingSystem() {
        return discovery.operatingSystem();
    }

    /**
     * Returns the CPUID vendor or Unknown.
     *
     * @return CPUID vendor or Unknown
     */
    @SuppressWarnings("unused")
    public String cpuVendor() {
        return discovery.cpuVendor();
    }

    /**
     * Returns the CPUID model when exposed.
     *
     * @return CPUID model when exposed
     */
    @SuppressWarnings("unused")
    public Optional<String> cpuModel() {
        return discovery.cpuModel();
    }

    /**
     * Returns whether the core module is permitted to make native calls.
     *
     * @return whether the core module is permitted to make native calls
     */
    public boolean nativeAccessEnabled() {
        return discovery.nativeAccessEnabled();
    }

    /**
     * Returns whether the CPU helper was loaded. A recursive query during the initial
     * resource lookup returns false without starting another load.
     *
     * @return whether the CPU helper was loaded
     */
    public boolean nativeLibraryLoaded() {
        return discovery.nativeLibraryLoaded();
    }

    /**
     * Returns whether RDRAND is usable.
     *
     * @return whether RDRAND is usable
     */
    public boolean rdrand() {
        return available(Source.RDRAND);
    }

    /**
     * Returns whether RDSEED is usable.
     *
     * @return whether RDSEED is usable
     */
    public boolean rdseed() {
        return available(Source.RDSEED);
    }

    /**
     * Returns whether RNDR is usable.
     *
     * @return whether RNDR is usable
     */
    public boolean rndr() {
        return available(Source.RNDR);
    }

    /**
     * Returns whether RNDRRS is usable.
     *
     * @return whether RNDRRS is usable
     */
    public boolean rndrrs() {
        return available(Source.RNDRRS);
    }

    /**
     * Returns whether this process supports the backend.
     *
     * @param source source to inspect
     * @return whether this process supports the backend
     */
    public boolean supports(Source source) {
        return available(source);
    }

    /**
     * Returns whether a reader was linked.
     *
     * @param source source to inspect
     * @return whether a reader was linked
     */
    public boolean available(Source source) {
        return discovery.available(source);
    }

    /**
     * Returns an immutable snapshot of all available sources. A later CPU discovery retry
     * leaves previously returned snapshots unchanged.
     *
     * @return available sources
     */
    public Set<Source> availableSources() {
        return discovery.availableSources();
    }

    /**
     * Returns an immutable snapshot of available instruction sources without initializing
     * the OS or JDK backend.
     *
     * @return available instruction sources
     */
    public Set<Source> hardwareSources() {
        return discovery.hardwareSources();
    }

    /**
     * Returns readiness and diagnostic details.
     *
     * @param source source to inspect
     * @return readiness and diagnostic details
     */
    public SourceInfo info(Source source) {
        return discovery.info(source);
    }

    /**
     * Returns an immutable snapshot of all supported and unsupported sources.
     *
     * @return all supported and unsupported sources
     */
    public Map<Source, SourceInfo> sources() {
        return discovery.sources();
    }

    /**
     * Returns the first available instruction in default preference order.
     *
     * @return first available instruction in default preference order
     */
    public Optional<Source> preferredHardwareSource() {
        return discovery.preferredHardwareSource();
    }
}
