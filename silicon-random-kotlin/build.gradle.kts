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
    kotlin("jvm")
    alias(libs.plugins.dokka)
    `maven-publish`
    signing
}
kotlin {
    explicitApi()
    @OptIn(org.jetbrains.kotlin.gradle.dsl.abi.ExperimentalAbiValidation::class)
    abiValidation()
    compilerOptions { freeCompilerArgs.add("-Xjspecify-annotations=strict") }
}
dependencies {
    api(project(":silicon-random"))
    testImplementation(kotlin("test-junit5"))
}

// Maven uses the Java component's sourcesJar, which includes Kotlin and module-info.java.
// Avoid a second archive task writing to the same release path.
tasks.named("kotlinSourcesJar") { enabled = false }

// Compile the descriptor against the Kotlin classes that will share its JAR.
tasks.compileJava {
    val classes = tasks.compileKotlin.flatMap { it.destinationDirectory }
    options.compilerArgumentProviders.add(CommandLineArgumentProvider {
        listOf("--patch-module", "com.smushytaco.siliconrandom.kotlin=" + classes.get().asFile.absolutePath)
    })
}

// The sole Java source is the JPMS descriptor. The published javadoc JAR uses Dokka.
tasks.javadoc {
    dependsOn(tasks.dokkaGenerateHtml)
    enabled = false
}
