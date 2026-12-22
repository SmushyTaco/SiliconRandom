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
    java
    kotlin("jvm")
}

dependencies {
    implementation(project(":silicon-random"))
    implementation(project(":silicon-random-kotlin"))
    implementation(libs.slf4j.api)
    compileOnly(libs.jspecify)
    runtimeOnly(libs.slf4j.simple)
}

for ((example, entryPoint) in mapOf("Inspect" to "Inspect", "Roll" to "RollKt")) {
    tasks.register<JavaExec>("run$example") {
        group = "application"
        description = "Run the $example example with native access enabled."
        classpath = sourceSets.main.get().runtimeClasspath
        mainClass.set("com.smushytaco.siliconrandom.examples.$entryPoint")
        jvmArgs("--enable-native-access=ALL-UNNAMED")
    }
}

// This internal tool exposes its entry points at package scope.
tasks.javadoc {
    (options as StandardJavadocDocletOptions).memberLevel = JavadocMemberLevel.PACKAGE
}
