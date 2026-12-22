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

package com.smushytaco.siliconrandom.verification;

import org.jspecify.annotations.NullMarked;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.jar.JarFile;

/** Checks the actual release archives, including sources, Javadoc and Dokka classifiers. */
@NullMarked
final class ReleaseJars {
    private static final String ROOT = "META-INF/com.smushytaco/silicon-random/native/";
    private static final Set<String> SOURCES = Set.of(
            "native/src/random.c", "native/src/arm.h", "native/src/windows-coverage.h",
            "native/src/windows-probe.c");

    private ReleaseJars() {}

    /** Enumerates the eight runtime libraries and the single production detection executable. */
    private static Set<String> runtimeEntries() {
        var names = new HashSet<String>();
        for (var cpu : Set.of("x86_64", "aarch64")) {
            names.add(ROOT + "windows-" + cpu + "/silicon.dll");
            names.add(ROOT + "macos-" + cpu + "/libsilicon.dylib");
            names.add(ROOT + "linux-" + cpu + "/libsilicon.so");
            names.add(ROOT + "freebsd-" + cpu + "/libsilicon.so");
        }
        names.add(ROOT + "windows-aarch64-probe/silicon-probe.exe");
        for (var name : Set.copyOf(names)) names.add(name + ".sha256");
        return names;
    }

    /** Rejects CI-only helpers even if copied outside the normal native resource directory. */
    private static boolean restricted(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        return path.startsWith(ROOT) || path.contains("src/test/") || path.startsWith("platform-tests/")
                || name.startsWith("ci-rng") || name.startsWith("instructiondiagnostic")
                || name.startsWith("nativeimagesmoke") || name.startsWith("nativeimagerecording")
                || name.startsWith("macos-rng") || name.startsWith("silicon-macos-rng")
                || name.startsWith("coverage-test") || name.equals("instruction-report.md")
                || name.endsWith(".c") || name.endsWith(".h") || name.endsWith(".sh")
                || name.endsWith(".exe") || name.endsWith(".dll") || name.endsWith(".dylib")
                || name.endsWith(".so") || name.endsWith(".o") || name.endsWith(".obj");
    }

    /** Resolves runtime initialization options against the packaged classes after package changes. */
    private static void verifyNativeImage(JarFile jar) throws IOException {
        String root = "META-INF/native-image/com.smushytaco/silicon-random/";
        var entry = jar.getJarEntry(root + "native-image.properties");
        if (entry == null || jar.getJarEntry(root + "reachability-metadata.json") == null)
            throw new IllegalStateException("Missing Native Image configuration in " + jar.getName());
        var properties = new Properties();
        try (var stream = jar.getInputStream(entry)) {
            properties.load(stream);
        }
        String prefix = "--initialize-at-run-time=";
        var required = new HashSet<>(Set.of("com.smushytaco.siliconrandom.Capabilities",
                "com.smushytaco.siliconrandom.internal.Engine"));
        for (String option : properties.getProperty("Args", "").split("\\s+")) {
            if (!option.startsWith(prefix)) continue;
            for (String name : option.substring(prefix.length()).split(",", -1)) {
                if (jar.getJarEntry(name.replace('.', '/') + ".class") == null)
                    throw new IllegalStateException("Missing Native Image runtime class " + name + " in " + jar.getName());
                required.remove(name);
            }
        }
        if (!required.isEmpty())
            throw new IllegalStateException("Missing Native Image runtime initialization for " + required);
    }

    /** Checks the archive against the native files permitted for its classifier. */
    private static void verify(Path path, Set<String> permitted, boolean core) throws IOException {
        var missing = new HashSet<>(permitted);
        try (var jar = new JarFile(path.toFile())) {
            if (core) verifyNativeImage(jar);
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                var entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                if (restricted(name) && !missing.remove(name))
                    throw new IllegalStateException("Unexpected native or diagnostic file in " + path + ": " + name);
            }
        }
        if (!missing.isEmpty()) throw new IllegalStateException("Missing from " + path + ": " + missing);
    }

    /**
     * Checks every supplied JAR and requires both core archives to be present.
     *
     * @param args release version followed by the JAR paths to inspect
     * @throws IOException if an archive cannot be read
     */
    static void main(String[] args) throws IOException {
        String base = "silicon-random-" + args[0];
        var required = new HashSet<>(Set.of(base + ".jar", base + "-sources.jar"));
        for (int i = 1; i < args.length; i++) {
            var path = Path.of(args[i]);
            String name = path.getFileName().toString();
            required.remove(name);
            if (name.equals(base + ".jar")) verify(path, runtimeEntries(), true);
            else if (name.equals(base + "-sources.jar")) verify(path, SOURCES, false);
            else verify(path, Set.of(), false);
        }
        if (!required.isEmpty()) throw new IllegalStateException("Missing core JARs: " + required);
    }
}
