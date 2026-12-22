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

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;

/** Isolates Windows ARM64 instruction faults from the JVM during CPU discovery. */
final class WindowsArmProbe {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private WindowsArmProbe() {}

    /**
     * Returns the common instruction mask, or zero when the probe cannot establish support.
     * Image validation and extraction errors retain the normal native discovery diagnostics.
     */
    static int detect() throws IOException {
        var image = NativeDigests.IMAGES.get("windows-aarch64-probe");
        if (image == null) return 0;
        byte[] bytes = image.load();
        Path executable = NativeFiles.extractProbe(NativeFiles.temporaryRoot(), bytes);
        try {
            return run(executable);
        } catch (IOException | SecurityException _) {
            // A policy may allow loading DLLs but prohibit spawning an executable.
            return 0;
        } finally {
            NativeFiles.removeExtracted(executable);
        }
    }

    /** Runs only the verified executable, with no shell, inherited application settings or output. */
    static int run(Path executable) throws IOException {
        var builder = new ProcessBuilder(executable.toString())
                .directory(executable.getParent().toFile())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().clear();
        return await(builder.start(), TIMEOUT);
    }

    /** Bounds the discovery delay and preserves cancellation of the calling thread. */
    static int await(Process child, Duration timeout) throws IOException {
        try {
            if (!child.waitFor(timeout)) return 0;
            return decode(child.exitValue());
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return 0;
        } finally {
            if (child.isAlive()) child.destroyForcibly();
        }
    }

    /** Accepts only the four tagged results emitted by windows-probe.c, never raw exit codes. */
    static int decode(int status) throws IOException {
        return switch (status) {
            case 0x53520000, 0x53520004, 0x53520008, 0x5352000c -> status & 12;
            default -> throw new IOException("Invalid Windows ARM64 probe exit status: " + status);
        };
    }
}
