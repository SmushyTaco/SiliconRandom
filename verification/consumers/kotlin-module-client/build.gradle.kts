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
    application
    kotlin("jvm")
}

dependencies {
    implementation("com.smushytaco:silicon-random-kotlin")
}

application {
    mainModule.set("sample.kotlin")
    mainClass.set("sample.KotlinConsumer")
}

// Run the descriptor and the compiled Kotlin code from the same modular artifact.
tasks.named<JavaExec>("run") {
    classpath = files(tasks.jar, configurations.runtimeClasspath)
}
