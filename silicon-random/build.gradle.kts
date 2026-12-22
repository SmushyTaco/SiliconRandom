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

plugins {
    `java-library`
    alias(libs.plugins.dokka)
    `maven-publish`
    signing
}

// Isolate cross-module smoke checks from the core's runtime and ordinary test dependencies.
val graalvmTest = sourceSets.create("graalvmTest")
dependencies {
    add(graalvmTest.implementationConfigurationName, project(":silicon-random-jca"))
    add(graalvmTest.implementationConfigurationName, project(":silicon-random-kotlin"))
    add(graalvmTest.compileOnlyConfigurationName, libs.jspecify)
}
tasks.check { dependsOn(graalvmTest.classesTaskName) }
rootProject.tasks.named<Sync>("preparePlatformTests") {
    from(graalvmTest.output) { into("graalvm") }
}

val nativeBuild = project(":silicon-random-native").layout.buildDirectory
val digests = files(nativeBuild.dir("generated/sources/digests"))
    .builtBy(":silicon-random-native:generateNativeDigests")
sourceSets.main { java.srcDir(digests) }

// Resolve implementation types for doclint without publishing them as API pages.
val javaSourcePath = sourceSets.main.map { it.java.sourceDirectories.asPath }
tasks.javadoc {
    exclude("**/siliconrandom/internal/**")
    (options as StandardJavadocDocletOptions).addStringOption("sourcepath", javaSourcePath.get())
}

tasks.named<Jar>("sourcesJar") {
    from("../silicon-random-native") {
        include("build.gradle.kts", "src/*.c", "src/*.h")
        into("native")
    }
}
tasks.processResources {
    dependsOn(":silicon-random-native:compileNatives")
    from(nativeBuild.dir("resources/native")) {
        into("META-INF/com.smushytaco/silicon-random/native")
    }
}
