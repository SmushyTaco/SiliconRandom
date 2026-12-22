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

import com.smushytaco.siliconrandom.internal.ffm.NativeAccess.ProbeFailure;
import com.smushytaco.siliconrandom.platform.FailureReason;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;

/** Isolates Windows ARM64 instruction faults from the JVM during CPU discovery. */
final class WindowsArmProbe {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private WindowsArmProbe() {}

    /**
     * Returns a verified common instruction mask. Only a completed negative probe returns zero.
     * Image validation and extraction errors retain the normal native discovery diagnostics.
     */
    static int detect() throws IOException {
        var image = NativeDigests.IMAGES.get("windows-aarch64-probe");
        if (image == null) throw new FileNotFoundException("Missing Windows ARM64 probe");
        byte[] bytes = image.load();
        Path executable = NativeFiles.extractProbe(NativeFiles.temporaryRoot(), bytes);
        try {
            return run(executable);
        } finally {
            NativeFiles.removeExtracted(executable);
        }
    }

    /** Runs only the verified executable, with no shell, inherited application settings or output. */
    static int run(Path executable) throws ProbeFailure {
        Process child;
        try {
            child = start(executable);
        } catch (IOException | SecurityException failure) {
            throw new ProbeFailure(FailureReason.PROBE_LAUNCH_FAILED,
                    "Cannot launch Windows ARM64 probe: " + failure.getMessage(), failure);
        }
        return await(child, TIMEOUT);
    }

    /** Starts a probe from its private directory with an empty environment. */
    private static Process start(Path executable) throws IOException {
        var builder = new ProcessBuilder(executable.toString())
                .directory(executable.getParent().toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        return builder.start();
    }

    /** Bounds the discovery delay and preserves cancellation of the calling thread. */
    static int await(Process child, Duration timeout) throws ProbeFailure {
        try {
            if (!child.waitFor(timeout))
                throw new ProbeFailure(FailureReason.PROBE_TIMEOUT,
                        "Windows ARM64 probe timed out after " + timeout);
            return decode(child.exitValue());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new ProbeFailure(FailureReason.PROBE_INTERRUPTED,
                    "Windows ARM64 probe interrupted", interrupted);
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    /** Only four tagged masks establish support. Coverage errors and raw exit codes fail closed. */
    static int decode(int status) throws ProbeFailure {
        return switch (status) {
            case 0x53520000, 0x53520004, 0x53520008, 0x5352000c -> status & 12;
            case 0x53520001 -> throw new ProbeFailure(FailureReason.PROBE_COVERAGE_INCOMPLETE,
                    "Incomplete or unstable Windows ARM64 processor coverage");
            case 0x53520002 -> throw new ProbeFailure(FailureReason.PROBE_AFFINITY_FAILED,
                    "Could not verify Windows ARM64 processor affinity");
            default -> throw new ProbeFailure(FailureReason.PROBE_INVALID_RESULT,
                    "Invalid Windows ARM64 probe exit status: 0x" + Integer.toHexString(status));
        };
    }
}
