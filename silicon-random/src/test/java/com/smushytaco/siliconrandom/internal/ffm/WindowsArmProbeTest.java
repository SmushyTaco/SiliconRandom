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

import com.smushytaco.siliconrandom.Hardware;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class WindowsArmProbeTest {
    @Test
    void acceptsOnlyTaggedInstructionMasks() throws IOException {
        assertEquals(0, WindowsArmProbe.decode(0x53520000));
        assertEquals(4, WindowsArmProbe.decode(0x53520004));
        assertEquals(8, WindowsArmProbe.decode(0x53520008));
        assertEquals(12, WindowsArmProbe.decode(0x5352000c));
        for (int status : new int[] {0, 1, 4, 8, 12, 0xc000001d, 0xc0000005, 0x5352000d, -1}) {
            assertThrows(IOException.class, () -> WindowsArmProbe.decode(status));
        }
    }

    @Test
    void rejectsTamperedProbeBeforeExtraction() throws IOException {
        var image = NativeDigests.IMAGES.get("windows-aarch64-probe");
        var bytes = image.load();
        bytes[bytes.length - 1] ^= 1;
        var stream = new ByteArrayInputStream(bytes);
        assertThrows(NativeImage.IntegrityFailure.class, () -> image.verify(stream));
    }

    @Test
    void timeoutTerminatesTheChild() throws Exception {
        Process child = blockedChild();
        try {
            assertEquals(0, WindowsArmProbe.await(child, Duration.ZERO));
            assertTrue(child.waitFor(Duration.ofSeconds(5)));
        } finally {
            child.destroyForcibly();
        }
    }

    @Test
    @SuppressWarnings("ResultOfMethodCallIgnored")
    void interruptTerminatesTheChildAndPreservesCancellation() throws Exception {
        Process child = blockedChild();
        try {
            Thread.currentThread().interrupt();
            assertEquals(0, WindowsArmProbe.await(child, Duration.ofSeconds(10)));
            assertTrue(Thread.interrupted());
            assertTrue(child.waitFor(Duration.ofSeconds(5)));
        } finally {
            Thread.interrupted();
            child.destroyForcibly();
        }
    }

    private static Process blockedChild() throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var classes = Path.of(BlockedChild.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        return new ProcessBuilder(java.toString(), "-cp", classes.toString(), BlockedChild.class.getName())
                .redirectErrorStream(true)
                .start();
    }

    static final class BlockedChild {
        @SuppressWarnings("ResultOfMethodCallIgnored")
        static void main() throws IOException {
            System.in.read();
        }
    }

    @Test
    @EnabledOnOs(value = OS.WINDOWS, architectures = {"aarch64", "arm64"})
    void packagedProbeAgreesWithDiscoveryAndAutomaticSelection(@TempDir Path temp) throws Exception {
        var image = NativeDigests.IMAGES.get("windows-aarch64-probe");
        var executable = NativeFiles.extractProbe(temp, image.load());
        int mask;
        try {
            mask = WindowsArmProbe.run(executable);
        } finally {
            NativeFiles.removeExtracted(executable);
        }
        assertFalse(Files.exists(executable.getParent()));
        var caps = Hardware.capabilities();
        assertEquals((mask & 4) != 0, caps.rndrrs());
        assertEquals((mask & 8) != 0, caps.rndr());
        Source preferred = switch (mask) {
            case 4, 12 -> Source.RNDRRS;
            case 8 -> Source.RNDR;
            default -> Source.OS;
        };
        assertSame(preferred, SiliconRandom.auto().source());
        assertSame(caps.rndr() ? Source.RNDR : Source.OS, SiliconRandom.fast().source());
    }
}
