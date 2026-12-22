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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.Security;

import static org.junit.jupiter.api.Assertions.*;

class NativeDirectoryTest {
    @Test
    void createsDistinctPrivateDirectories(@TempDir Path root) throws Exception {
        var os = SiliconRandom.capabilities().operatingSystem();
        var first = NativeFiles.createDirectory(root, os);
        var second = NativeFiles.createDirectory(root, os);
        assertNotEquals(first, second);
        for (var directory : java.util.List.of(first, second)) {
            assertEquals(root, directory.getParent());
            assertTrue(directory.getFileName().toString().matches("silicon-[0-9a-f]{32}"));
            assertTrue(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS));
            if (root.getFileSystem().supportedFileAttributeViews().contains("posix"))
                assertEquals(PosixFilePermissions.fromString("rwx------"),
                        Files.getPosixFilePermissions(directory));
        }
    }

    @Test
    void directoryNamingDoesNotRequireSunDrbg(@TempDir Path temp) throws Exception {
        PortableFallbackTest.run(Probe.class, "--enable-native-access=ALL-UNNAMED",
                "-Djava.io.tmpdir=" + temp);
    }

    static final class Probe {
        static void main() throws Exception {
            var root = Path.of(System.getProperty("java.io.tmpdir"));
            var os = SiliconRandom.capabilities().operatingSystem();
            Security.removeProvider("SUN");
            var directory = NativeFiles.createDirectory(root, os);
            if (!Files.isDirectory(directory)) throw new AssertionError(directory);
            Files.delete(directory);
        }
    }
}
