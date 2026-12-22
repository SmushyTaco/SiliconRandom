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

package com.smushytaco.siliconrandom.jca;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.platform.Availability;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.security.Security;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Each child starts before the JDK's temporary-file helper has chosen a default provider. */
class ProviderStartupTest {
    @ParameterizedTest
    @ValueSource(strings = {"temp", "core", "default", "factory", "concurrent"})
    void firstProviderPreservesDiscovery(String order, @TempDir Path temp) throws Exception {
        var paths = new ArrayList<String>();
        // The child JVM needs both the SLF4J API and the test runtime's logging provider.
        for (var type : List.of(Probe.class, SiliconRandomProvider.class, SiliconRandom.class,
                LoggerFactory.class, LoggerFactory.getILoggerFactory().getClass())) {
            paths.add(Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString());
        }
        // Gradle separates core classes and resources. A platform test uses the packaged JAR.
        var resources = SiliconRandom.class.getResource("/META-INF/com.smushytaco/silicon-random/native/");
        if (resources != null && resources.getProtocol().equals("file")) {
            paths.add(Path.of(resources.toURI()).getParent().getParent().getParent().getParent().toString());
        }

        var log = temp.resolve("probe.log");
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--enable-native-access=ALL-UNNAMED", "-Djava.io.tmpdir=" + temp,
                "-cp", String.join(File.pathSeparator, paths), Probe.class.getName(), order);
        builder.environment().keySet().removeAll(
                Set.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS"));
        var process = builder.redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(40, TimeUnit.SECONDS), "Provider initialization hung: " + order);
            var output = Files.readString(log).strip();
            assertEquals(0, process.exitValue(), output);
            assertTrue(output.endsWith("hardware=" + SiliconRandom.capabilities().hardwareSources()), output);
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
        try (var entries = Files.list(temp)) {
            assertFalse(entries.anyMatch(path -> path.getFileName().toString().startsWith("silicon-")));
        }
    }

    static final class Probe {
        static void main(String[] args) throws Exception {
            if (Security.insertProviderAt(new SiliconRandomProvider(), 1) != 1)
                throw new AssertionError("Provider was not installed first");
            switch (args[0]) {
                case "temp" -> tempDirectory();
                case "core" -> SiliconRandom.auto().nextLong();
                case "default" -> new SecureRandom().nextLong();
                case "factory" -> SiliconSecureRandom.create().nextLong();
                case "concurrent" -> concurrentStartup();
                default -> throw new AssertionError(args[0]);
            }
            var random = new SecureRandom();
            if (!random.getProvider().getName().equals(SiliconRandomProvider.NAME))
                throw new AssertionError(random.getProvider());
            random.nextLong();
            var caps = SiliconRandom.capabilities();
            if (!caps.nativeLibraryLoaded()) throw new AssertionError(caps.sources());
            for (var source : Source.values()) {
                if (source.isHardware()
                        && source.info().availability() == Availability.NATIVE_LIBRARY_MISSING)
                    throw new AssertionError(source.info());
            }
            // Initialize logging only after exercising the requested provider startup order.
            LoggerFactory.getLogger(Probe.class).info("hardware={}", caps.hardwareSources());
        }

        private static void tempDirectory() throws Exception {
            Files.delete(Files.createTempDirectory("provider-test-"));
        }

        private static void concurrentStartup() throws Exception {
            var ready = new CountDownLatch(2);
            var select = new FutureTask<>(() -> {
                ready.countDown();
                ready.await();
                return SiliconRandom.auto().nextLong();
            });
            var directory = new FutureTask<>(() -> {
                ready.countDown();
                ready.await();
                tempDirectory();
                return null;
            });
            Thread.ofPlatform().daemon().start(select);
            Thread.ofPlatform().daemon().start(directory);
            select.get(25, TimeUnit.SECONDS);
            directory.get(25, TimeUnit.SECONDS);
        }
    }
}
