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

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.platform.Architecture;
import com.smushytaco.siliconrandom.platform.Availability;
import org.jspecify.annotations.NullMarked;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

/** Compares the packaged core with independent, single-instruction child processes in CI. */
@NullMarked
final class InstructionDiagnostic {
    private InstructionDiagnostic() {}

    // Exit protocol shared with silicon-random-native/src/test/ci-rng.c.
    private static final int EXECUTED = 40;
    private static final int UNSUPPORTED = 41;
    private static final int UNKNOWN = 42;
    private static final int NO_FLAG = 43;
    private static final int ABSENT = 44;
    private static final int FLAGS = 64;

    /** Runs the native helper once per query. No random bytes reach Java or the logs. */
    private static int query(Path executable, String mode) throws InterruptedException {
        var command = new ProcessBuilder(executable.toString())
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        command.environment().put("SR_DIAGNOSTIC", mode);
        try {
            var child = command.start();
            try {
                if (!child.waitFor(Duration.ofSeconds(10))) return UNKNOWN;
                int status = child.exitValue();
                return status == 0xc000001d ? UNSUPPORTED : status;
            } finally {
                if (child.isAlive()) child.destroyForcibly();
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not start " + executable, failure);
        }
    }

    /** Formats one observation without interpreting missing Windows ARM64 flags as a rejection. */
    static String row(Source source, int flags, Availability detected, int result) {
        int bit = switch (source) {
            case RNDR, RDRAND -> 1;
            case RNDRRS, RDSEED -> 2;
            default -> throw new IllegalArgumentException("Expected an instruction");
        };
        boolean advertised = (flags & bit) != 0;
        String flag = switch (flags) {
            case FLAGS, FLAGS + 1, FLAGS + 2, FLAGS + 3 -> advertised ? "Yes" : "No";
            case ABSENT -> "Absent";
            case NO_FLAG -> "No OS flag";
            default -> "Unknown";
        };
        String execution = switch (result) {
            case EXECUTED -> "Executed";
            case UNSUPPORTED -> "Illegal instruction";
            default -> "Inconclusive";
        };
        boolean executed = result == EXECUTED;
        boolean flagMatches = switch (flags) {
            case NO_FLAG -> true;
            case ABSENT -> !executed;
            case FLAGS, FLAGS + 1, FLAGS + 2, FLAGS + 3 -> advertised == executed;
            default -> false;
        };
        boolean agrees = flagMatches && (result == EXECUTED || result == UNSUPPORTED)
                && detected == (executed ? Availability.AVAILABLE : Availability.UNSUPPORTED_CPU);
        return "| " + source + " | " + flag + " | " + detected + " | " + execution + " | "
                + (agrees ? "OK" : "Review") + " |\n";
    }

    /**
     * Writes a Markdown report for the current target using the staged library.
     *
     * @param args native diagnostic executable and summary file
     * @throws IOException if writing the summary fails
     * @throws InterruptedException if the runner cancels a probe
     */
    static void main(String[] args) throws IOException, InterruptedException {
        var executable = Path.of(args[0]).toAbsolutePath();
        var caps = SiliconRandom.capabilities();
        boolean arm = caps.architecture() == Architecture.AARCH64;
        var random = arm ? Source.RNDR : Source.RDRAND;
        var seed = arm ? Source.RNDRRS : Source.RDSEED;
        int flags = query(executable, "F");
        int randomResult = query(executable, "R");
        int seedResult = query(executable, "S");
        var model = caps.cpuModel().orElseGet(() -> System.getenv().getOrDefault("SR_CPU_MODEL", "Unknown"));
        var flag = arm ? switch (caps.operatingSystem()) {
            case MACOS -> "hw.optional.arm.FEAT_RNG";
            case WINDOWS -> "Windows ARM64";
            default -> "HWCAP2_RNG";
        } : "CPUID";
        String report = "### Random instructions on " + caps.operatingSystem() + " / " + caps.architecture()
                + "\n\nCPU — " + model.replaceAll("[^a-zA-Z0-9 ()_.+/@,-]", " ").strip()
                + "\n\n| Instruction | " + flag + " | SiliconRandom | Isolated sample | Result |\n"
                + "| --- | --- | --- | --- | --- |\n"
                + row(random, flags, caps.info(random).availability(), randomResult)
                + row(seed, flags, caps.info(seed).availability(), seedResult);
        Files.writeString(Path.of(args[1]), report);
    }
}
