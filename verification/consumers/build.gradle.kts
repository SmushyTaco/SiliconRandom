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

import java.util.*

plugins {
    java
    alias(libs.plugins.kotlin.jvm) apply false
}

val release: String = Properties().apply {
    providers.fileContents(layout.projectDirectory.file("../../gradle.properties")).asText.get()
        .reader().use { load(it) }
}.getProperty("version")?.takeIf { it.isNotBlank() }
    ?: error("Set a nonblank version in the repository root's gradle.properties.")
val jdk = libs.versions.java.get().toInt()

// Keep the BOM and libraries on the staging repository even in an IDE composite.
// Explicit project dependencies between the consumer applications still work.
allprojects {
    pluginManager.withPlugin("java") {
        extensions.configure<JavaPluginExtension> {
            toolchain.languageVersion.set(JavaLanguageVersion.of(jdk))
            toolchain.vendor.set(JvmVendorSpec.ADOPTIUM)
        }
    }
    configurations.configureEach {
        resolutionStrategy.useGlobalDependencySubstitutionRules.set(false)
    }
}

// Use the packaged applications and their staged dependencies as the complete module path.
// Keep JUnit and other test dependencies out of the linked runtime.
dependencies {
    runtimeOnly(project(":module-client"))
    runtimeOnly(project(":kotlin-module-client"))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.jspecify)
    testRuntimeOnly(libs.junit.launcher)
}

// Use exactly the staged module path tested below, without putting JUnit on the module path.
tasks.register<Sync>("prepareGraalvmConsumers") {
    group = "verification"
    description = "Package the JPMS consumer tests and staged modules for the GraalVM JVM matrix."
    into(layout.buildDirectory.dir("graalvm-consumers"))
    from(sourceSets.test.get().output) { into("tests") }
    from(configurations.runtimeClasspath) { into("modules") }
}

tasks.test {
    useJUnitPlatform()
    val modules = files(configurations.runtimeClasspath)
    inputs.files(modules).withPropertyName("consumerModules").withNormalizer(ClasspathNormalizer::class.java)
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dconsumer.modules=" + modules.asPath) })
}

subprojects {
    pluginManager.withPlugin("application") {
        dependencies {
            add("implementation", platform("com.smushytaco:silicon-random-bom:$release"))
        }
        val clientCheck = tasks.named("check") { dependsOn("run") }
        rootProject.tasks.named("check") { dependsOn(clientCheck) }
    }
}
