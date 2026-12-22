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
    application
}
dependencies {
    implementation(project(":silicon-random"))
    implementation(project(":silicon-random-jca"))
    implementation(project(":silicon-random-kotlin"))
    implementation(libs.jmh)
    implementation(libs.bc)
    implementation(libs.slf4j.api)
    runtimeOnly(libs.slf4j.simple)
    annotationProcessor(libs.jmh.processor)
    if (providers.gradleProperty("hwrandJar").isPresent)
        runtimeOnly(files(providers.gradleProperty("hwrandJar").get()))
}
application {
    mainClass.set("org.openjdk.jmh.Main")
    applicationDefaultJvmArgs = listOf("--enable-native-access=ALL-UNNAMED")
}
tasks.withType<Javadoc>().configureEach { exclude("**/jmh_generated/**") }
