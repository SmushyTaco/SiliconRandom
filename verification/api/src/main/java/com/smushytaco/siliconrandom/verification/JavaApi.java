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

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.classfile.ClassFile;
import java.lang.module.ModuleDescriptor;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.jar.JarFile;
import java.util.spi.ToolProvider;

/**
 * Captures public module declarations, types, constants, generic signatures and JVM descriptors.
 */
final class JavaApi {
    private JavaApi() {}

    private static String snapshot(String file) throws Exception {
        var names = new ArrayList<String>();
        var output = new StringWriter();
        try (var jar = new JarFile(file)) {
            var module =
                    ModuleDescriptor.read(jar.getInputStream(jar.getJarEntry("module-info.class")));
            output.write("module " + module.name() + "\n");
            module.exports().stream().sorted().forEach(x -> output.write("exports " + x + "\n"));
            module.requires().stream()
                    .sorted()
                    .forEach(x -> output.write("requires " + x.modifiers().stream().sorted().toList()
                            + " " + x.name() + "\n"));
            module.provides().stream().sorted().forEach(x -> output.write("provides " + x + "\n"));
            for (var entry : jar.stream().toList()) {
                if (!entry.getName().endsWith(".class")) continue;
                var type = ClassFile.of().parse(jar.getInputStream(entry).readAllBytes());
                if (type.flags().has(AccessFlag.PUBLIC)) {
                    String name = type.thisClass().asInternalName().replace('/', '.');
                    String packageName = name.substring(0, name.lastIndexOf('.'));
                    if (module.exports().stream().anyMatch(export ->
                            !export.isQualified() && export.source().equals(packageName))) {
                        names.add(name);
                    }
                }
            }
        }
        names.sort(null);
        var args =
                new ArrayList<>(
                        java.util.List.of("-classpath", file, "-protected", "-s", "-constants"));
        args.addAll(names);
        var javap = ToolProvider.findFirst("javap").orElseThrow();
        var writer = new PrintWriter(output);
        if (javap.run(writer, writer, args.toArray(String[]::new)) != 0)
            throw new IllegalStateException(output.toString());
        String api = output.toString();
        if (api.contains("com.smushytaco.siliconrandom.internal.")
                || api.contains("com/smushytaco/siliconrandom/internal/")) {
            throw new IllegalStateException("An implementation type leaked into the exported API");
        }
        return api
                .lines()
                .filter(line -> !line.startsWith("Compiled from "))
                .map(String::stripTrailing)
                .collect(java.util.stream.Collectors.joining("\n", "", "\n"));
    }

    /**
     * Compares compiled JARs with the reviewed baselines or deliberately updates them.
     *
     * @param args check or update mode followed by library JAR paths
     * @throws Exception if API inspection or baseline processing fails
     */
    static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        boolean update = args[0].equals("update");
        for (int i = 1; i < args.length; i++) {
            String content = snapshot(args[i]);
            String name = content.lines().findFirst().orElseThrow().substring("module ".length());
            Path baseline = Path.of("verification", "api", name + ".api");
            if (update) {
                Files.writeString(baseline, content);
            } else if (!Files.exists(baseline)
                    || !Files.readString(baseline).replace("\r\n", "\n").equals(content)) {
                Path actual = Path.of("build", "api", name + ".actual");
                Files.createDirectories(actual.getParent());
                Files.writeString(actual, content);
                throw new IllegalStateException(
                        "Java API changed. Compare "
                                + baseline
                                + " with "
                                + actual
                                + " and run updateJavaApi only after review.");
            }
        }
    }
}
