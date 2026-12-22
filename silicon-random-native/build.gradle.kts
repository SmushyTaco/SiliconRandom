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

import java.security.MessageDigest
import java.util.*

plugins { base }

enum class TargetOS(
    val triple: String,
    val library: String,
    val linker: String,
    val flavor: String
) {
    Windows("pc-windows-msvc", "silicon.dll", "lld-link", "link"),
    Linux("unknown-linux-gnu", "libsilicon.so", "ld.lld", "gnu"),
    FreeBSD("unknown-freebsd14", "libsilicon.so", "ld.lld", "gnu"),
    MacOS("apple-macos11", "libsilicon.dylib", "ld64.lld", "darwin")
}

@CacheableTask
abstract class CompileNative @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val os: Property<TargetOS>
    @get:Input abstract val cpu: Property<String>

    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val source: RegularFileProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val clang: RegularFileProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val linker: RegularFileProperty

    @get:OutputFile abstract val library: RegularFileProperty
    @get:OutputFile abstract val checksum: RegularFileProperty

    @TaskAction
    fun compile() {
        val platform = os.get()
        val arch = cpu.get()
        val arm = arch == "aarch64"
        val output = library.get().asFile
        val scratch = temporaryDir
        val driver = linker.get().asFile
        val obj = "random.o"

        fun link(vararg arguments: String) {
            exec.exec {
                workingDir(scratch)
                executable(driver)
                if (driver.name == "lld" || driver.name == "lld.exe") args("-flavor", platform.flavor)
                args(*arguments)
            }
        }

        exec.exec {
            workingDir(scratch)
            executable(clang.get().asFile)
            args("--target=$arch-${platform.triple}", "-O2", "-ffreestanding", "-fno-stack-protector",
                "-fvisibility=hidden", "-Wall", "-Werror")
            if (platform == TargetOS.Windows) args("-fms-extensions", "-fasync-exceptions")
            else args("-fPIC")
            args("-c", source.get().asFile, "-o", obj)
        }

        when (platform) {
            TargetOS.Windows -> {
                // The ARM64 feature probe uses structured exception handling.
                val imports = if (arm) {
                    scratch.resolve("ntdll.def").writeText("LIBRARY ntdll.dll\nEXPORTS\n__C_specific_handler\n")
                    link("/lib", "/machine:arm64", "/def:ntdll.def", "/out:ntdll.lib")
                    arrayOf("ntdll.lib")
                } else emptyArray()
                link("/dll", "/noentry", "/nodefaultlib", "/noimplib", "/timestamp:0",
                    "/out:$output", obj, *imports)
            }
            TargetOS.MacOS -> link(
                "-dylib", "-arch", if (arm) "arm64" else arch, "-platform_version", "macos", "11.0", "11.0",
                "-install_name", "@rpath/${output.name}", "-adhoc_codesign", "-o", output.path, obj
            )
            TargetOS.Linux, TargetOS.FreeBSD -> link(
                "-m", if (arm) "aarch64elf" else "elf_x86_64", "-shared",
                "-z", "noexecstack", "-z", "relro", "-z", "now", "--no-undefined",
                "-soname", output.name, "-o", output.path, obj
            )
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(output.readBytes())
        checksum.get().asFile.writeText(HexFormat.of().formatHex(digest))
    }
}

// Resolve tools only when a native task is requested. Test-only CI jobs use prebuilt libraries.
val searchPath = providers.gradleProperty("llvmBin").orElse(providers.environmentVariable("PATH"))
fun llvmTool(vararg names: String): Provider<RegularFile> {
    val suffix = if (File.separatorChar == '\\') ".exe" else ""
    return layout.file(searchPath.map { path ->
        val dirs = path.split(File.pathSeparatorChar).filter(String::isNotBlank)
        names.firstNotNullOfOrNull { tool ->
            dirs.firstNotNullOfOrNull { dir ->
                File(dir.trim('"'), tool + suffix).takeIf { it.isFile }
            }
        } ?: throw GradleException("Cannot find ${names.joinToString(" or ")}. Install Clang and LLVM LLD on PATH or set -PllvmBin=/path/to/llvm/bin.")
    })
}

val compiler = llvmTool("clang")
val compileNatives = tasks.register("compileNatives") {
    group = "build"
    description = "Build all bundled CPU libraries and their SHA-256 checksums."
}

/** Builds the core's trusted size and digest table from the exact CPU images being packaged. */
@CacheableTask
abstract class GenerateNativeDigests : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val template: RegularFileProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val images: ConfigurableFileCollection
    @get:Input abstract val paths: ListProperty<String>
    @get:Input abstract val documentationOnly: Property<Boolean>
    @get:OutputDirectory abstract val destination: DirectoryProperty

    /** Refuses partial sets and stale sidecars, including when CI supplies prebuilt images. */
    @TaskAction
    fun generate() {
        val root = images.singleFile
        val files = paths.get().sorted()
        val docsWithoutImages = documentationOnly.get() && files.none { root.resolve(it).exists() }
        val entries = if (docsWithoutImages) "" else files.joinToString(",\n            ") { path ->
            val image = root.resolve(path)
            check(image.isFile && image.length() in 1L..1_048_576L) { "Missing or invalid helper: $path" }
            val digest = MessageDigest.getInstance("SHA-256").digest(image.readBytes())
            val hex = HexFormat.of().formatHex(digest)
            val sidecar = root.resolve("$path.sha256")
            check(sidecar.length() == 64L && sidecar.readText() == hex) {
                "Stale or missing SHA-256 for $path"
            }
            val target = path.substringBefore('/')
            """Map.entry("$target", new NativeImage("$path", ${image.length()}, "$hex"))"""
        }
        val file = destination.file(
            "com/smushytaco/siliconrandom/internal/ffm/NativeDigests.java"
        ).get().asFile
        file.parentFile.mkdirs()
        val source = template.get().asFile.readText()
        val marker = "/* NATIVE_IMAGES */"
        check(marker in source) { "Missing $marker in NativeDigests template" }
        file.writeText(source.replace(marker, entries))
    }
}

val requestedTasks = gradle.startParameter.taskNames
val generateNativeDigests = tasks.register<GenerateNativeDigests>("generateNativeDigests") {
    group = "build"
    description = "Generate NativeDigests.java with the sizes and SHA-256 checksums of the bundled CPU libraries."
    dependsOn(compileNatives)
    template.set(layout.projectDirectory.file("src/templates/NativeDigests.java"))
    images.from(layout.buildDirectory.dir("resources/native"))
    destination.set(layout.buildDirectory.dir("generated/sources/digests"))
    // The Pages job compiles the Java API without shipping any native resources.
    documentationOnly.set(requestedTasks.isNotEmpty() &&
        requestedTasks.all { it.substringAfterLast(':') == "dokkaGenerateHtml" })
}

for (platform in TargetOS.entries) {
    val driver = llvmTool(platform.linker, "lld")
    for ((arch, label) in listOf("x86_64" to "X64", "aarch64" to "Arm64")) {
        val target = "${platform.name.lowercase()}-$arch"
        val path = "$target/${platform.library}"
        val binary = "resources/native/$path"
        generateNativeDigests.configure { paths.add(path) }
        val compile = tasks.register<CompileNative>("compile$platform$label") {
            group = "build"
            description = "Build the CPU library for $target."
            os.set(platform)
            cpu.set(arch)
            source.set(layout.projectDirectory.file("src/random.c"))
            clang.set(compiler)
            linker.set(driver)
            library.set(layout.buildDirectory.file(binary))
            checksum.set(layout.buildDirectory.file("$binary.sha256"))
        }
        compileNatives.configure { dependsOn(compile) }
    }
}

tasks.assemble { dependsOn(compileNatives) }
