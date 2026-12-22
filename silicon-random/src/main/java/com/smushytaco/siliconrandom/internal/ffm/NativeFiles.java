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
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.platform.OperatingSystem;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HexFormat;

/** Creates private helper directories and cleans up extracted images. */
final class NativeFiles {
    private NativeFiles() {}

    /**
     * Generates a directory suffix independently of the default JCA provider. Using the JDK's
     * temporary-file helper here can recursively select SiliconRandom while it is initializing.
     * A runtime without the SUN DRBG can still use the native OS for directory names.
     */
    private static String directorySuffix(OperatingSystem platform) throws IOException {
        byte[] bytes = new byte[16];
        try {
            SecureRandom.getInstance("DRBG", "SUN").nextBytes(bytes);
        } catch (GeneralSecurityException unavailable) {
            try (var arena = Arena.ofConfined()) {
                var buffer = arena.allocate(bytes.length);
                Engine.read(Source.OS, NativeAccess.os(platform), buffer, bytes.length);
                buffer.asByteBuffer().get(bytes);
            } catch (RuntimeException | LinkageError failure) {
                var error = new IOException("Cannot generate a CPU helper directory name", failure);
                error.addSuppressed(unavailable);
                throw error;
            }
        }
        return HexFormat.of().formatHex(bytes);
    }

    /** Atomically claims a new private directory. Never reuse or clean up a colliding path. */
    static Path createDirectory(Path root, OperatingSystem os) throws IOException {
        boolean posix = root.getFileSystem().supportedFileAttributeViews().contains("posix");
        for (int attempt = 1; ; attempt++) {
            var dir = root.resolve("silicon-" + directorySuffix(os));
            try {
                if (!posix) return Files.createDirectory(dir);
                return Files.createDirectory(
                        dir,
                        PosixFilePermissions.asFileAttribute(
                                PosixFilePermissions.fromString("rwx------")));
            } catch (FileAlreadyExistsException collision) {
                if (attempt == 8) throw collision;
            }
        }
    }

    static Path extract(Path root, OperatingSystem os, byte[] image) throws IOException {
        return extract(root, os, image, System.mapLibraryName("silicon"));
    }

    /** Writes a verified probe in a fresh directory, separate from the long-lived DLL. */
    static Path extractProbe(Path root, byte[] image) throws IOException {
        return extract(root, OperatingSystem.WINDOWS, image, "silicon-probe.exe");
    }

    private static Path extract(Path root, OperatingSystem os, byte[] image, String name)
            throws IOException {
        Path dir = createDirectory(root, os);
        Path path = dir.resolve(name);
        try {
            return Files.write(path, image, StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            removeExtracted(path);
            throw failure;
        }
    }

    static void removeExtracted(Path path) {
        try {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.getParent());
        } catch (IOException _) {
            deferRemoval(path);
        }
    }

    static void deferRemoval(Path path) {
        path.getParent().toFile().deleteOnExit();
        path.toFile().deleteOnExit();
    }

    /** Read the property on every discovery attempt, before an empty path can resolve to the working directory. */
    static Path temporaryRoot() throws IOException {
        String configured = System.getProperty("java.io.tmpdir");
        if (configured == null || configured.isBlank())
            throw new IOException("CPU helper requires a nonblank java.io.tmpdir");
        try {
            return Path.of(configured).toAbsolutePath();
        } catch (InvalidPathException invalid) {
            throw new IOException("Invalid java.io.tmpdir for CPU helper extraction", invalid);
        }
    }
}
