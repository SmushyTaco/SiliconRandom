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

package com.smushytaco.siliconrandom.internal.ffm;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.NativeRandomException;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.OperatingSystem;
import org.jspecify.annotations.Nullable;

import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.Serial;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.Locale;

import static java.lang.foreign.ValueLayout.*;

/** The entire FFM boundary. No native method is linked on the portable JDK-only path. */
public final class NativeAccess {
    private NativeAccess() {}

    /** The isolated instruction probe could not establish a reliable CPU feature mask. */
    public static final class ProbeFailure extends IOException {
        @Serial private static final long serialVersionUID = 1L;

        private final FailureReason reason;

        /**
         * Creates an inconclusive instruction probe result.
         *
         * @param reason failure reported by the probe or its host
         * @param message reason support could not be determined
         */
        public ProbeFailure(FailureReason reason, String message) {
            super(message);
            this.reason = reason;
        }

        /** Retains the underlying launch or interruption failure for strict source requests. */
        ProbeFailure(FailureReason reason, String message, Throwable cause) {
            this(reason, message);
            initCause(cause);
        }
    }

    /**
     * Classifies CPU helper errors at the native boundary without interpreting exception text.
     *
     * @param failure error encountered while loading or probing the helper
     * @return the specific verification, probe, storage or linking failure
     */
    public static FailureReason failureReason(Throwable failure) {
        return switch (failure) {
            case NativeImage.IntegrityFailure integrity -> integrity.reason;
            case ProbeFailure probe -> probe.reason;
            case java.util.zip.ZipException _, EOFException _ -> FailureReason.NATIVE_ARCHIVE_CORRUPT;
            case FileNotFoundException _ -> FailureReason.NATIVE_LIBRARY_MISSING;
            case IOException _ -> FailureReason.NATIVE_IO_FAILED;
            case LinkageError _, IllegalArgumentException _ -> FailureReason.NATIVE_LINK_FAILED;
            default -> FailureReason.DISCOVERY_FAILED;
        };
    }

    private static MethodHandle function(
            SymbolLookup library, String name, MemoryLayout result, MemoryLayout... args) {
        return Linker.nativeLinker()
                .downcallHandle(library.findOrThrow(name), FunctionDescriptor.of(result, args));
    }

    /** Resolves the current target and validates its bytes before creating any temporary file. */
    private static byte[] cpuImage(OperatingSystem os, Architecture arch) throws IOException {
        String target = (os.name() + "-" + arch.name()).toLowerCase(Locale.ROOT);
        var image = NativeDigests.IMAGES.get(target);
        if (image == null) throw new FileNotFoundException("No CPU helper for " + target);
        return image.load();
    }

    static MethodHandle fillHandle(SymbolLookup library) {
        return function(library, "sr_fill", JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT);
    }

    private static boolean armRng(OperatingSystem os, Arena arena) throws Throwable {
        var libc = Linker.nativeLinker().defaultLookup();
        var value = arena.allocate(JAVA_LONG);
        // AT_HWCAP2 = 26 and HWCAP2_RNG = bit 16 on both Linux and FreeBSD.
        return switch (os) {
            case LINUX ->
                    ((long) function(libc, "getauxval", JAVA_LONG, JAVA_LONG).invokeExact(26L)
                                    & (1L << 16))
                            != 0;
            case FREEBSD ->
                    (int)
                                            function(
                                                            libc,
                                                            "elf_aux_info",
                                                            JAVA_INT,
                                                            JAVA_INT,
                                                            ADDRESS,
                                                            JAVA_INT)
                                                    .invokeExact(26, value, 8)
                                    == 0
                            && (value.get(JAVA_LONG, 0) & (1L << 16)) != 0;
            case MACOS -> {
                var size = arena.allocate(JAVA_LONG);
                size.set(JAVA_LONG, 0, 4L);
                var sysctl =
                        function(
                                libc,
                                "sysctlbyname",
                                JAVA_INT,
                                ADDRESS,
                                ADDRESS,
                                ADDRESS,
                                ADDRESS,
                                JAVA_LONG);
                yield (int)
                                        sysctl.invokeExact(
                                                arena.allocateFrom("hw.optional.arm.FEAT_RNG"),
                                                value,
                                                size,
                                                MemorySegment.NULL,
                                                0L)
                                == 0
                        && value.get(JAVA_INT, 0) != 0;
            }
            default -> false;
        };
    }

    /** CPU capabilities and reader factory. The native handle stays inside the FFM package. */
    public static final class Cpu {
        private final int mask;
        private final String vendor;
        private final String model;
        private final MethodHandle fill;
        private final @Nullable WindowsBinding windows;

        private Cpu(int mask, String vendor, String model, MethodHandle fill,
                @Nullable WindowsBinding windows) {
            this.mask = mask;
            this.vendor = vendor;
            this.model = model;
            this.fill = fill;
            this.windows = windows;
        }

        /** {@return the CPU vendor string, or an empty string when unavailable} */
        public String vendor() {
            return vendor;
        }

        /** {@return the CPU model string, or an empty string when unavailable} */
        public String model() {
            return model;
        }

        private static int bit(Source source) {
            return switch (source) {
                case RDSEED -> 1;
                case RDRAND -> 2;
                case RNDRRS -> 4;
                case RNDR -> 8;
                default -> throw new IllegalArgumentException("Expected a CPU source");
            };
        }

        /**
         * Checks the native helper's capability bit for a CPU source.
         *
         * @param source affected randomness source
         * @return whether the platform advertises the instruction
         */
        public boolean supports(Source source) {
            return (mask & bit(source)) != 0;
        }

        /**
         * Creates a reader bound to one supported instruction.
         *
         * @param source affected randomness source
         * @return the reader for the requested source
         */
        public Reader reader(Source source) {
            int instruction = bit(source);
            if ((mask & instruction) == 0) throw new IllegalArgumentException("Unsupported instruction");
            if (windows != null) return windows.reader(fill, instruction);
            return (output, length) -> (int) fill.invokeExact(instruction, output, length);
        }
    }

    /**
     * Verifies and links the CPU helper for this platform.
     *
     * @param os host operating system
     * @param arch host processor architecture
     * @return the linked CPU helper
     * @throws Throwable if native discovery or linking fails
     */
    public static Cpu cpu(OperatingSystem os, Architecture arch) throws Throwable {
        byte[] image = cpuImage(os, arch);
        Path path = NativeFiles.extract(NativeFiles.temporaryRoot(), os, image);
        var windows = os == OperatingSystem.WINDOWS ? new WindowsBinding(image, path) : null;
        try (Arena arena = Arena.ofConfined()) {
            // On Unix the mapped image survives unlinking. Its handle keeps the automatic
            // arena alive for as long as this binding is reachable, including during shutdown.
            var library =
                    SymbolLookup.libraryLookup(
                            path, windows == null ? Arena.ofAuto() : windows.lifetime);
            var fill = fillHandle(library);
            var info = arena.allocate(65, 8);
            int mask;
            if (arch == Architecture.AARCH64 && os == OperatingSystem.WINDOWS) {
                mask = WindowsArmProbe.detect();
            } else if (arch == Architecture.AARCH64) {
                mask = armRng(os, arena) ? 12 : 0;
            } else {
                var features = function(library, "sr_features", JAVA_INT, ADDRESS);
                mask = (int) features.invokeExact(info);
            }
            var cpu =
                    new Cpu(
                            mask,
                            info.getString(0).strip(),
                            info.getString(16).strip(),
                            fill,
                            windows);
            if (windows != null) windows.register();
            return cpu;
        } catch (Throwable failure) {
            if (windows != null) windows.run();
            throw failure;
        } finally {
            if (windows == null) NativeFiles.removeExtracted(path);
        }
    }

    /**
     * Links the native random function for the selected OS.
     *
     * @param os host operating system
     * @return a reader for the system randomness service
     */
    public static Reader os(OperatingSystem os) {
        return switch (os) {
            case WINDOWS -> {
                var dll = SymbolLookup.libraryLookup("bcrypt.dll", Arena.global());
                var fill =
                        function(
                                dll,
                                "BCryptGenRandom",
                                JAVA_INT,
                                ADDRESS,
                                ADDRESS,
                                JAVA_INT,
                                JAVA_INT);
                yield (out, n) -> {
                    int result = (int) fill.invokeExact(MemorySegment.NULL, out, n, 2);
                    if (result != 0)
                        throw new NativeRandomException(
                                "BCryptGenRandom",
                                result,
                                switch (result) {
                                    case 0xc0000008 -> "invalid algorithm handle";
                                    case 0xc000000d -> "invalid parameter";
                                    case 0xc0000017 -> "insufficient memory";
                                    default -> "Windows NTSTATUS";
                                });
                    return n;
                };
            }
            case MACOS -> {
                // Let dyld resolve the framework from its shared cache. The Path overload
                // requires a real file on disk before it calls the dynamic loader.
                var security =
                        SymbolLookup.libraryLookup(
                                "/System/Library/Frameworks/Security.framework/Security",
                                Arena.global());
                var fill =
                        function(
                                security,
                                "SecRandomCopyBytes",
                                JAVA_INT,
                                ADDRESS,
                                JAVA_LONG,
                                ADDRESS);
                yield (out, n) -> {
                    int result = (int) fill.invokeExact(MemorySegment.NULL, (long) n, out);
                    if (result != 0)
                        throw new NativeRandomException(
                                "SecRandomCopyBytes",
                                result,
                                switch (result) {
                                    case -50 -> "invalid parameter";
                                    case -108 -> "memory allocation failed";
                                    case -25291 -> "security service unavailable";
                                    default -> "macOS Security framework status";
                                });
                    return n;
                };
            }
            case LINUX, FREEBSD -> UnixRandom.link(os);
            default -> throw new UnsupportedOperationException(os.name());
        };
    }
}
