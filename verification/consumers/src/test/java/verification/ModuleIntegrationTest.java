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

package verification;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.module.ModuleDescriptor;
import java.lang.module.ModuleFinder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static java.lang.module.ModuleDescriptor.Requires.Modifier.STATIC;
import static java.lang.module.ModuleDescriptor.Requires.Modifier.TRANSITIVE;
import static org.junit.jupiter.api.Assertions.*;

/** Exercises the staged release JARs in fresh JVMs, without putting JUnit on their module path. */
@NullMarked
final class ModuleIntegrationTest {
    private static final String CORE = "com.smushytaco.siliconrandom";
    private static final String KOTLIN = CORE + ".kotlin";
    private static final String JCA = CORE + ".jca";
    private static final String MODULES = System.getProperty("consumer.modules");
    private static final Path JDK = Path.of(System.getProperty("java.home"));
    private static final String NATIVE = "--enable-native-access=" + CORE;
    private static final String KOTLIN_MAIN = "sample.kotlin/sample.KotlinConsumer";
    private static final String PROVIDER_MAIN = "consumer/consumer.ProviderDiscovery";

    /** Checks the actual descriptors, including optional dependencies and encapsulation. */
    @Test
    void publishedDescriptors() throws IOException {
        var paths = Arrays.stream(MODULES.split(Pattern.quote(File.pathSeparator)))
                .map(Path::of).toArray(Path[]::new);
        var finder = ModuleFinder.of(paths);
        checkDescriptor(finder, CORE, Set.of(CORE, CORE + ".config", CORE + ".exception",
                CORE + ".listener", CORE + ".platform", CORE + ".report"),
                Map.of("jdk.jfr", Set.of(STATIC)));
        checkDescriptor(finder, KOTLIN, Set.of(KOTLIN),
                Map.of(CORE, Set.of(TRANSITIVE), "kotlin.stdlib", Set.of(TRANSITIVE)));
        checkDescriptor(finder, JCA, Set.of(JCA), Map.of(CORE, Set.of(TRANSITIVE)));
    }

    /** Verifies an explicit, null-marked module and its public surface. */
    private static void checkDescriptor(ModuleFinder finder, String name, Set<String> exports,
            Map<String, Set<ModuleDescriptor.Requires.Modifier>> dependencies) throws IOException {
        var module = finder.find(name).orElseThrow();
        var descriptor = module.descriptor();
        assertFalse(descriptor.isAutomatic(), name);
        assertFalse(descriptor.isOpen(), name);
        assertTrue(descriptor.opens().isEmpty(), name);
        assertTrue(descriptor.exports().stream().noneMatch(ModuleDescriptor.Exports::isQualified), name);
        assertEquals(exports, descriptor.exports().stream()
                .map(ModuleDescriptor.Exports::source).collect(Collectors.toSet()), name);
        var requires = descriptor.requires().stream().collect(Collectors.toMap(
                ModuleDescriptor.Requires::name, ModuleDescriptor.Requires::modifiers));
        assertNotNull(requires.remove("java.base"), name);
        assertEquals(Set.of(STATIC, TRANSITIVE), requires.remove("org.jspecify"), name);
        assertEquals(dependencies, requires, name);
        var services = descriptor.provides().stream().collect(Collectors.toMap(
                ModuleDescriptor.Provides::service, ModuleDescriptor.Provides::providers));
        assertEquals(name.equals(JCA)
                ? Map.of("java.security.Provider", List.of(JCA + ".SiliconRandomProvider"))
                : Map.of(), services, name);
        try (var reader = module.open();
                var input = reader.open("module-info.class").orElseThrow()) {
            var annotations = ClassFile.of().parse(input.readAllBytes())
                    .findAttribute(Attributes.runtimeVisibleAnnotations()).orElseThrow();
            assertTrue(annotations.annotations().stream().anyMatch(annotation ->
                    annotation.className().equalsString("Lorg/jspecify/annotations/NullMarked;")), name);
        }
    }

    /** Launches a named Kotlin application that requires only the extensions module. */
    @Test
    void kotlinConsumer() throws Exception {
        run(JDK, "java", "--module-path", MODULES, "-m", KOTLIN_MAIN);
    }

    /** Resolves the provider through the module service declaration without global registration. */
    @Test
    void discoversProvider() throws Exception {
        run(JDK, "java", "--module-path", MODULES, "-m", PROVIDER_MAIN);
    }

    /** Links both applications and runs them with no external class path or module path. */
    @Test
    void linkedRuntime(@TempDir Path directory) throws Exception {
        Path image = directory.resolve("image");
        run(JDK, "jlink", "--module-path", MODULES, "--add-modules", "consumer,sample.kotlin",
                "--output", image.toString());
        var modules = Files.readString(image.resolve("release"));
        assertFalse(modules.contains("jdk.jfr"), "Flight Recorder must stay optional");
        assertFalse(modules.contains("org.jspecify"), "JSpecify must stay optional");
        run(image, "java", NATIVE, "-m", "consumer/consumer.Main");
        run(image, "java", "-m", KOTLIN_MAIN);
        run(image, "java", "-m", PROVIDER_MAIN);
    }

    /** Runs a tool from the selected JDK or linked image with bounded execution time. */
    private static void run(Path home, String tool, String... arguments) throws Exception {
        String suffix = File.separatorChar == '\\' ? ".exe" : "";
        var command = new ProcessBuilder(home.resolve("bin").resolve(tool + suffix).toString());
        command.command().addAll(List.of(arguments));
        var process = command.inheritIO().start();
        try {
            assertTrue(process.waitFor(2, TimeUnit.MINUTES), () -> "Timed out " + command.command());
            assertEquals(0, process.exitValue(), () -> "Failed " + command.command());
        } finally {
            if (process.isAlive()) process.destroyForcibly().waitFor();
        }
    }
}
