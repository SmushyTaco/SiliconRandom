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
    base
    `jvm-toolchains`
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.dokka)
    alias(libs.plugins.yumiGradleLicenser)
    alias(libs.plugins.dotenv)
}

tasks.named<UpdateDaemonJvm>("updateDaemonJvm") {
    languageVersion = libs.versions.gradleJava.map { JavaLanguageVersion.of(it.toInt()) }
    vendor = JvmVendorSpec.ADOPTIUM
    // A standalone -p verification/consumers invocation reads its own daemon criteria.
    val generated = propertiesFile
    val consumerCriteria = layout.projectDirectory.file("verification/consumers/gradle/gradle-daemon-jvm.properties")
    outputs.file(consumerCriteria)
    doLast { generated.get().asFile.copyTo(consumerCriteria.asFile, overwrite = true) }
}

// A single tree also covers native code, examples and the independent consumer build.
license {
    rule(file("HEADER"))
    projectCreationYear.set(2026)
    include("**/*.java", "**/*.kt", "**/*.kts", "**/*.c", "**/*.h")
    exclude("**/build/**", "**/.gradle/**", "**/.kotlin/**", "**/.idea/**", "**/out/**")
    registerTasks("repository", fileTree(projectDir).matching(asPatternFilterable()))
}

// Local builds apply headers before reading sources. CI and standalone checks only verify.
val applyHeaders = tasks.named("applyLicenses")
if (!providers.environmentVariable("CI").isPresent) {
    tasks.assemble { dependsOn(applyHeaders) }
}
tasks.named("checkLicenseRepository") { mustRunAfter(applyHeaders) }
subprojects {
    tasks.matching { it.name.startsWith("compile") || it.name in setOf("sourcesJar", "generateNativeDigests") }.configureEach {
        mustRunAfter(applyHeaders)
    }
}

repositories { mavenCentral() }

// Only the three public API modules contribute to the combined Pages site.
dependencies {
    dokka(project(":silicon-random"))
    dokka(project(":silicon-random-jca"))
    dokka(project(":silicon-random-kotlin"))
}
dokka {
    moduleName.set("SiliconRandom")
    dokkaPublications.html { failOnWarning.set(true) }
}
tasks.check { dependsOn(tasks.dokkaGenerateHtml) }

nmcpAggregation { publishAllChecksums = true }
val catalog = libs
val javaLevel = libs.versions.java.get().toInt()
val passphrase = providers.environmentVariable("PASSPHRASE").orElse(env.fetch("PASSPHRASE"))
val keyFile = layout.projectDirectory.file("private-key.asc")
val licenseFile = layout.projectDirectory.file("LICENSE")
val releaseMetadata = listOf("developer_id", "developer_name", "developer_email", "url", "license_name",
    "license_url", "license_distribution").associateWith { providers.gradleProperty(it).get() }
// Ordinary builds and local staging need no credentials. Reject unsigned Central uploads.
if (!keyFile.asFile.exists()) {
    allprojects {
        tasks.matching { it.name.contains("Publish", ignoreCase = true) && it.name.contains("ToCentral") }
            .configureEach {
                doFirst { throw GradleException("Signing requires private-key.asc in the repository root.") }
            }
    }
}
// FreeBSD and Windows ARM64 run the packaged libraries and JUnit suite without Gradle.
val testConsole = configurations.create("testConsole") {
    isCanBeConsumed = false
}
dependencies { add(testConsole.name, libs.junit.console) }
val preparePlatformTests = tasks.register<Sync>("preparePlatformTests") {
    group = "verification"
    description = "Stage the compiled tests, production JARs and JUnit console for platform tests."
    into(layout.buildDirectory.dir("platform-tests"))
    from(testConsole) { into("lib") }
    // Multiple test suites use the same dependency JARs.
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

val apiJars = files()
val releaseJars = files()
val staging = layout.buildDirectory.dir("staging")

// IntelliJ's Kotlin importer discovers this task even on the first sync, before it
// requests the consumer classpaths. Keep ordinary builds and CI staging independent.
val prepareKotlinIdeaImport = tasks.register("prepareKotlinIdeaImport") {
    group = "ide"
    description = "Stage SiliconRandom's Maven publications for the IntelliJ consumer import."
}

subprojects {
    group = rootProject.group
    version = rootProject.version
    repositories { mavenCentral() }
    val artifactName = name
    val bom = artifactName == "silicon-random-bom"
    val kotlinModule = artifactName == "silicon-random-kotlin"

    pluginManager.withPlugin("java") {
        extensions.configure<JavaPluginExtension> {
            toolchain.languageVersion.set(JavaLanguageVersion.of(javaLevel))
            toolchain.vendor.set(JvmVendorSpec.ADOPTIUM)
        }
    }

    pluginManager.withPlugin("java-library") {
        extensions.configure<JavaPluginExtension> {
            withSourcesJar()
            if (!kotlinModule) withJavadocJar()
        }
        dependencies {
            add("compileOnlyApi", catalog.jspecify)
            add("testImplementation", catalog.jspecify)
            add("testImplementation", platform(catalog.junit.bom))
            add("testImplementation", catalog.junit.jupiter)
            add("testRuntimeOnly", catalog.junit.launcher)
        }
        if (artifactName != "benchmarks") {
            val tests = extensions.getByType<SourceSetContainer>().named("test")
            val library = tasks.named<Jar>("jar")
            if (!kotlinModule) apiJars.from(library)
            val dependencies = configurations.named("testRuntimeClasspath")
            preparePlatformTests.configure {
                from(tests.map { it.output }) { into("tests") }
                into("lib") { from(library, dependencies) }
            }
        }
        tasks.withType<JavaCompile>().configureEach {
            options.encoding = "UTF-8"
            options.release.set(javaLevel)
        }
        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            jvmArgs("--enable-native-access=ALL-UNNAMED")
            testLogging {
                events("failed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
        tasks.withType<Javadoc>().configureEach {
            options.encoding = "UTF-8"
            (options as StandardJavadocDocletOptions).apply {
                addBooleanOption("Xdoclint:all", true)
                addBooleanOption("Werror", true)
            }
        }
        tasks.withType<Jar>().configureEach { from(licenseFile) { into("META-INF") } }
    }

    pluginManager.withPlugin("org.jetbrains.dokka") {
        if (!kotlinModule) {
            dependencies { add("dokkaPlugin", catalog.dokkaJavaPlugin) }
            tasks.named("check") { dependsOn("javadoc") }
        }
        val moduleIntro = layout.projectDirectory.file("Module.md")
        extensions.configure<org.jetbrains.dokka.gradle.DokkaExtension> {
            dokkaSourceSets.configureEach {
                includes.from(moduleIntro)
                perPackageOption {
                    matchingRegex.set("""com\.smushytaco\.siliconrandom\.internal(\..*)?""")
                    suppress.set(true)
                }
                reportUndocumented.set(true)
                jdkVersion.set(javaLevel)
                enableJdkDocumentationLink.set(false)
                enableKotlinStdLibDocumentationLink.set(false)
            }
            dokkaPublications.html { failOnWarning.set(true) }
        }
        val docsDir = layout.buildDirectory.dir("dokka/html")
        val dokkaJar = tasks.register<Jar>("dokkaJar") {
            group = JavaBasePlugin.DOCUMENTATION_GROUP
            description = "Packages this module's Dokka HTML documentation."
            dependsOn("dokkaGenerateHtml")
            archiveClassifier.set(if (kotlinModule) "javadoc" else "dokka")
            from(docsDir)
        }
        tasks.named("assemble") { dependsOn(dokkaJar) }
        pluginManager.withPlugin("maven-publish") {
            extensions.getByType<PublishingExtension>().publications.withType<MavenPublication>().configureEach {
                artifact(dokkaJar)
            }
        }
    }

    pluginManager.withPlugin("maven-publish") {
        val component = components[if (bom) "javaPlatform" else "java"]
        if (!bom) releaseJars.from(tasks.withType<Jar>())
        tasks.withType<AbstractPublishToMaven>().configureEach {
            dependsOn(":checkReleaseJars")
        }
        val summary = when (artifactName) {
            "silicon-random-jca" -> "JCA SecureRandom provider with supplemental hardware entropy"
            "silicon-random-kotlin" -> "Kotlin extensions for SiliconRandom"
            "silicon-random-bom" -> "Version constraints for SiliconRandom"
            else -> "Hardware and operating system randomness through Java FFM"
        }
        extensions.configure<PublishingExtension> {
            repositories { maven { name = "staging"; url = staging.get().asFile.toURI() } }
            publications.create<MavenPublication>("maven") {
                from(component)
                pom {
                    name.set(artifactName)
                    description.set(summary)
                    url.set(releaseMetadata.getValue("url"))
                    licenses { license {
                        name.set(releaseMetadata.getValue("license_name"))
                        url.set(releaseMetadata.getValue("license_url"))
                        distribution.set(releaseMetadata.getValue("license_distribution"))
                    } }
                    developers { developer {
                        id.set(releaseMetadata.getValue("developer_id"))
                        name.set(releaseMetadata.getValue("developer_name"))
                        email.set(releaseMetadata.getValue("developer_email"))
                    } }
                    scm {
                        url.set(releaseMetadata.getValue("url"))
                        connection.set("scm:git:" + releaseMetadata.getValue("url") + ".git")
                        developerConnection.set(connection.get())
                    }
                }
            }
        }
        // Gradle already tracks the publication files as inputs. Each module owns a
        // separate local output directory, so a missing or changed artifact restages it.
        val moduleDir = staging.get().dir("${group.toString().replace('.', '/')}/$artifactName")
        val stagePublication = tasks.named("publishMavenPublicationToStagingRepository") {
            outputs.dir(moduleDir)
        }
        prepareKotlinIdeaImport.configure { dependsOn(stagePublication) }

        pluginManager.withPlugin("signing") {
            if (keyFile.asFile.exists()) {
                val publications = extensions.getByType<PublishingExtension>().publications
                extensions.configure<SigningExtension> {
                    useInMemoryPgpKeys(providers.fileContents(keyFile).asText.get(), passphrase.getOrElse(""))
                    sign(publications)
                }
            }
        }
    }
}

// Verify the public Java surface using the same JDK as the library. Kotlin uses its own ABI dump.
val apiTool = configurations.create("apiTool") {
    isCanBeConsumed = false
}
dependencies { add(apiTool.name, project(":api-verification")) }
val apiJdk = javaToolchains.launcherFor {
    languageVersion.set(JavaLanguageVersion.of(javaLevel))
    vendor.set(JvmVendorSpec.ADOPTIUM)
}
val checkReleaseJars = tasks.register<JavaExec>("checkReleaseJars") {
    group = "verification"
    description = "Verify native files and GraalVM metadata and exclude CI diagnostics from release JARs."
    javaLauncher.set(apiJdk)
    classpath = apiTool
    mainClass.set("com.smushytaco.siliconrandom.verification.ReleaseJars")
    inputs.files(releaseJars)
    args(project.version.toString())
    val jars = releaseJars
    argumentProviders.add(CommandLineArgumentProvider { jars.files.map { it.absolutePath }.sorted() })
}
tasks.check { dependsOn(checkReleaseJars) }

for (mode in listOf("check", "update")) {
    val apiTask = tasks.register<JavaExec>("${mode}JavaApi") {
        group = "verification"
        description = if (mode == "check") "Verify the Java API baselines." else "Regenerate the Java API baselines."
        javaLauncher.set(apiJdk)
        inputs.files(apiJars)
        classpath = apiTool
        mainClass.set("com.smushytaco.siliconrandom.verification.JavaApi")
        args(mode)
        val jars = apiJars
        argumentProviders.add(CommandLineArgumentProvider { jars.files.map { it.absolutePath }.sorted() })
    }
    if (mode == "check") tasks.check { dependsOn(apiTask) }
}
