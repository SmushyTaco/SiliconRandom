# Contributing

Thank you for your interest in contributing! We welcome bug reports, fixes,
documentation improvements, and new features.

Please read the following before submitting a contribution.

---

## Contributor License Agreement (CLA)

This project requires a **Contributor License Agreement (CLA)** for all
contributions.

### Individual Contributors

If you are contributing as an individual, you must sign the
**Individual Contributor License Agreement (ICLA)**:

- [ICLA.md](./ICLA.md)

The ICLA is signed **once** and applies to **all current and future
contributions**. A CLA check will run automatically on your first pull request.

### Contributions on Behalf of a Company

If you are contributing on behalf of an employer or other legal entity, your
company must have a signed **Corporate Contributor License Agreement (CCLA)**
on file:

- [CCLA.md](./CCLA.md)

A CCLA is signed **once per company** and covers all authorized contributors
from that company. If a contribution appears to be made on behalf of a company,
you may be asked to confirm this before the pull request is merged.

---

## How CLA Checks Work

This repository uses an automated CLA check:

- If you have not yet signed the required CLA, the check will fail
- You will be prompted to review and agree to the CLA
- Pull requests cannot be merged until the CLA check passes

Once signed, you will not be asked again.

---

## Submitting Contributions

1. Fork the repository
2. Create a new branch for your change
3. Make your changes with clear commit messages
4. Open a pull request describing your changes

By submitting a contribution, you confirm that you have the right to submit it
under the terms of the applicable CLA.

---

## Questions

If you are unsure whether your contribution is individual or company-sponsored,
or if you have questions about the CLA process, feel free to ask in your pull
request or open an issue.

We’re happy to help.

---

# Developing SiliconRandom

## Toolchain

On Unix, use `bash ./gradlew` if the executable bit was lost in a Windows checkout.

Use JDK 25, Clang and LLVM LLD. Gradle uses your installed LLVM tools. The wrapper selects Gradle and the version catalog pins JUnit 6, Kotlin and Dokka. Compilation produces all eight CPU libraries and the Windows ARM64 probe on one host without target SDKs. The build expects `clang`, `lld-link`, `ld.lld` and `ld64.lld` on PATH. The generic `lld` driver also works when individual front ends are unavailable.

Gradle and the Java and Kotlin toolchains use Eclipse Temurin (Adoptium). In `gradle/libs.versions.toml`, `java` selects the compilation toolchain and `gradleJava` selects the Gradle daemon JDK. After changing `gradleJava`, run `./gradlew updateDaemonJvm` from the repository root with network access. Commit both generated `gradle/gradle-daemon-jvm.properties` files, one at the root and one under `verification/consumers`, alongside the catalog.

- On Ubuntu 26.04, enable the [official LLVM APT repository](https://apt.llvm.org/) for Resolute and the major version selected in `gradle/libs.versions.toml`. For LLVM 23, install `clang-23 lld-23 llvm-23` and prepend `/usr/lib/llvm-23/bin` to PATH.
- On macOS install Homebrew `llvm` and `lld` and prepend both formulae's `bin` directories to PATH.
- On Windows use the LLVM distribution with LLD. Run `.\gradlew.bat` in PowerShell.

To select a specific LLVM installation, pass `-PllvmBin=/path/to/llvm/bin` instead of changing PATH. This replaces the search path for both Clang and LLD. CI installs the newest available patch release for the selected major and prints the installed versions in the build log. Local builds use the tools you supply.

```sh
./gradlew build
./gradlew publishAllPublicationsToStagingRepository
```

`build` runs JUnit 6, Javadoc with full doclint and warnings as errors, and Dokka with undocumented declarations reported and warnings treated as errors. HTML output is under each module's `build/docs/javadoc` or `build/dokka/html`. Local Maven artifacts go to `build/staging`. The configuration cache is enabled. Kotlin build telemetry is disabled to work around a service restoration error with this compiler and wrapper combination.

## Source layout

The core entry points live in `com.smushytaco.siliconrandom`. Group public types by purpose in `config`, `exception`, `listener`, `platform` and `report`. Document each package in a null-marked `package-info.java`.

- `internal` owns discovery, source selection, readers, hardware recovery and counters. `internal.ffm` owns helper files, native bindings and Windows cleanup. `internal.jfr` isolates Flight Recorder references.
- These implementation packages stay unexported. Java API snapshots cover exported types and reject internal names in public signatures. Javadoc resolves internal dependencies from the source path. Dokka suppresses internal packages.
- Tests follow the packages they exercise. Keep tests needing package-private access with their implementation. `TestSources` and `BenchmarkSources` supply synthetic backends from their own source sets.
- Benchmark groups cover adapters, native calls, generation, reporting and selection. The 64 KiB BC comparison includes two 32 KiB provider calls and copying both blocks into the destination. Native image verification shares the helper package for package-private access. Filter JMH by simple class name to run a group across package moves.
- Kotlin files share the `ExtensionsKt` JVM facade through `@file:JvmName` and `@file:JvmMultifileClass`. Keep those annotations on any new extension file.

## License headers

The root Gradle build uses Yumi Licenser and the shared [HEADER](HEADER) template.
Local `./gradlew build` and `./gradlew assemble` runs apply headers automatically.
Run `./gradlew applyLicenses` to update headers without compiling, or
`./gradlew checkLicenses` to check them without changing files.
CI checks headers without rewriting the checkout.

Run these tasks from the repository root. They cover Java, Kotlin, Kotlin build scripts,
C sources and headers, including examples, benchmarks, tests and the separate consumer build.
Generated build output and Gradle wrapper scripts are excluded.

## API documentation

Run `./gradlew :dokkaGenerateHtml` and open `build/dokka/html/index.html` to preview the combined site. The leading colon selects the root task. It aggregates the core and JCA modules with Java signatures and the extensions with Kotlin signatures. Each module supplies a short introduction in `Module.md`. The BOM, benchmarks and native build project have no separate API pages.

The core and JCA modules each publish a standard `-javadoc.jar` from the JDK javadoc tool and a separate `-dokka.jar` with Dokka HTML. The Kotlin module publishes only `-javadoc.jar` for documentation, with Dokka HTML inside. GitHub Pages uses Dokka for all three modules. Use standard block `@return` tags and explicit descriptions for inherited methods so Dokka renders them correctly.

In the GitHub repository, select **Settings → Pages → Build and deployment → Source → GitHub Actions**. Publishing a GitHub release triggers [the Pages workflow](.github/workflows/publish-dokka.yml). Each release replaces the combined site. For a documentation-only checkout without LLVM, run `./gradlew :dokkaGenerateHtml -x :silicon-random-native:compileNatives`. Use the normal build for release artifacts so they include native libraries.

## Release checks

Run `./gradlew build publishAllPublicationsToStagingRepository` followed by `./gradlew :silicon-random-consumers:check`. Keep these as separate invocations so the artifacts exist before Gradle resolves the consumer dependencies. The standalone command `./gradlew -p verification/consumers check` also works.

Open the repository root in IntelliJ IDEA with the bundled Kotlin plugin enabled. On the first Gradle sync and after `clean`, the Kotlin importer runs `prepareKotlinIdeaImport` to stage the BOM and three libraries locally before resolving the four clients in `silicon-random-consumers`. Make sure the IDE can find JDK 25, Clang and LLD. The first sync builds the native libraries and documentation, so it can take longer.

Reload Gradle after changing published code or metadata. Gradle skips up-to-date publications and restores missing or changed artifacts in `build/staging`. This task only publishes locally. If your IDE lacks the Kotlin import hook, run `./gradlew publishAllPublicationsToStagingRepository` before reloading.

The consumer build disables composite dependency substitution and resolves SiliconRandom and its BOM exclusively from `build/staging`. It compiles and runs Java and Kotlin clients on both the class path and the module path. The named Kotlin client declares only the extensions module, exercising transitive readability of the core and Kotlin standard library.

The consumer build runs four JUnit 6 integration tests. They check the three published module descriptors and their JSpecify annotations, launch the Kotlin consumer, discover the JCA provider with `ServiceLoader`, and build a temporary `jlink` image. The image runs both consumers and the provider check without an external module path, JSpecify or Flight Recorder. Use a full JDK 25 with `jlink` and either JMOD files or support for linking from its runtime image.

To repeat just the four integration tests after staging, run `./gradlew -p verification/consumers :test --rerun-tasks`.

The main build checks Java signatures and module exports against `verification/api/*.api` and Kotlin JVM declarations against `silicon-random-kotlin/api/*.api`. For a deliberate change, run `./gradlew updateJavaApi :silicon-random-kotlin:updateKotlinAbi`, review the baseline diff and rerun the build. A signature diff needs review even for additions. The checks cannot detect changes to runtime semantics.

## Native library tasks

The Kotlin DSL registers one library task per OS and architecture and a separate `compileWindowsArm64Probe` task. The configuration cache lets Gradle schedule independent targets concurrently within its worker limit. Each task tracks its C source and headers, compiler, linker, platform and CPU, and writes a binary and its SHA-256 digest. A regular build runs the aggregate task automatically.

```sh
./gradlew :silicon-random-native:compileNatives
./gradlew :silicon-random-native:compileFreeBSDArm64
```

Use `compile` followed by `Windows`, `Linux`, `MacOS` or `FreeBSD`, then `X64` or `Arm64`. The outputs go to `silicon-random-native/build/resources/native/`. To force recompilation after changing system libraries behind the compiler, use `--rerun-tasks`. CI builds the binaries once, then tests those same files on the target systems.

`:silicon-random-native:generateNativeDigests` validates all eight libraries, the probe executable and their build checksums, then generates the package-private `NativeDigests` class for Java compilation. The source JAR includes the generated metadata. The core packages the images and inspection checksums under `META-INF/com.smushytaco/silicon-random/native/`. The runtime uses the sizes and digests compiled into the core. Keep the GraalVM resource pattern in sync with this path. The documentation-only Pages command can compile an empty table on a fresh checkout without native images. A partial set fails the build.

## Validate a platform

Run `./gradlew test --no-build-cache` on the target JVM. The native tests require CPU library loading and the native OS service. Instruction tests take the hardware path only for advertised instructions and verify rejection on unsupported hosts. Scripted readers cover partial writes, successful zero values, retries, paired CPU fallback and recovery, concurrent source attribution, timeouts and malformed backend counts. The core tests cover JFR event contents, interrupted reads, extended startup checks, recovery windows, per-request measurements and overlapping native calls. Child JVMs verify fallback with only java.base available and lazy discovery with native access enabled.

On real hardware, use `SiliconRandom.capabilities()` to inspect the operating system, architecture and available sources. A VM can mask CPU features. A process that cannot execute files under its temp directory may need a private executable directory supplied via `-Djava.io.tmpdir=...`.

Each of the eight CI targets reports its CPU model when available, the platform feature flags, SiliconRandom's discovery result and an isolated execution attempt for each instruction. The native diagnostic checks CPUID on x64, `HWCAP2_RNG` on Linux and FreeBSD ARM64, and `hw.optional.arm.FEAT_RNG` on macOS ARM64. Windows ARM64 has no corresponding OS flag, so CI compares discovery directly with execution.

Check the job summary for rows marked **Review**. A disagreement or incomplete observation produces a warning. Each sample runs in a separate process on a scheduler-selected core. A successful sample cannot establish support on every processor, and an instruction can execute without returning entropy. These diagnostics never enable a runtime source.

Run `./gradlew checkReleaseJars` to verify packaging. This check also runs during `check` and before Maven publication. It checks that the core carries Native Image metadata and that each runtime initialization entry resolves to a packaged class. It checks the native files allowed in the core and source archives and rejects CI diagnostics in binary, sources, Javadoc and Dokka JARs. The Windows ARM64 runtime probe belongs in the core JAR. The independent instruction diagnostic belongs only in the CI test bundle.

### GraalVM verification

Run `./gradlew build preparePlatformTests publishAllPublicationsToStagingRepository` followed by `./gradlew :silicon-random-consumers:check :silicon-random-consumers:prepareGraalvmConsumers` with the project's Temurin toolchain. The [GraalVM jobs](.github/workflows/build.yml) reuse the same packaged libraries and consumer modules on Linux x64 and ARM64, macOS ARM64 and Windows x64. The JVM suite includes the JPMS, ServiceLoader and jlink tests. The Native Image executable uses only the standalone checks, library JARs, Kotlin standard library and JSpecify.

To reproduce the Linux or macOS Native Image check locally, put GraalVM 25 on PATH and run these commands in Bash from the repository root.

```bash
cd build/platform-tests
jars=(lib/silicon-random-*.jar lib/kotlin-stdlib-*.jar lib/jspecify-*.jar)
cp=$(IFS=:; echo "graalvm:${jars[*]}")
native-image --no-fallback -Ob --enable-native-access=ALL-UNNAMED --enable-monitoring=jfr \
  -cp "$cp" com.smushytaco.siliconrandom.NativeImageSmoke silicon-smoke
settings=()
for event in Selection Generation Transition RetryStall Failure; do
  settings+=("+com.smushytaco.siliconrandom.$event#enabled=true")
done
jfr configure --input none --output smoke.jfc "${settings[@]}"
./silicon-smoke -XX:StartFlightRecording=settings=smoke.jfc,filename=smoke.jfr,dumponexit=true
java -cp graalvm com.smushytaco.siliconrandom.NativeImageRecording smoke.jfr
```

On Windows use the PowerShell step in the workflow. GraalVM 25 supports native recording on the Unix targets in this matrix. Windows runs the executable without JFR and retains the JVM recording tests.

The smoke check requires CPU helper loading and real OS, JDK and automatic reads. It covers bounded numbers, UUIDs, native memory, the Kotlin DSL and adapter, the JCA wrapper and provider reseeding. Scripted readers exercise paired fallback, recovery and retry exhaustion on any CPU. The host JVM reads the native recording and verifies all five event types, including the transition directions and retry threshold. The `graalvmTest` source set stays out of all published artifacts.

### Packaged platform tests

CI compiles the JUnit suite once on Linux using Temurin. Windows ARM64 runs those tests with native Microsoft OpenJDK 25. The job checks that the JVM detects `WINDOWS/AARCH64` to guard against x64 emulation.

The [CI workflow](.github/workflows/build.yml) uses [vmactions/freebsd-vm](https://github.com/vmactions/freebsd-vm) to boot FreeBSD 15.2 on x86-64 and ARM64. Both guests test the Linux build's production JARs with OpenJDK 25. ARM64 runs under emulation. Check real hardware separately when validating CPU-specific behavior.

Run `./gradlew preparePlatformTests` on the build host and copy `build/platform-tests` to a FreeBSD machine to reproduce the guest test. From that directory, run the following command with OpenJDK 25 installed.

```sh
java --enable-native-access=ALL-UNNAMED -cp 'tests:lib/*' \
  org.junit.platform.console.ConsoleLauncher execute --scan-class-path=tests --fail-if-no-tests
```

## Measure performance

Use JMH for controlled comparisons. The benchmarks accept `AUTO` to prefer fresh entropy with temporary CPU fallback and `FAST` to skip per-read seeding. The random benchmark shares one generator among workers. The direct-buffer benchmark uses one generator per worker. Bulk scores are operations per second, with one block per operation.

```sh
./gradlew :benchmarks:installDist
benchmarks/build/install/benchmarks/bin/benchmarks RandomBenchmark.bulk -p size=4096 -t 4 -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks NativeBenchmark.direct -p backend=AUTO,FAST,OS,JDK
benchmarks/build/install/benchmarks/bin/benchmarks SharingBenchmark -t 8 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks 'NativeBenchmark.(heap|direct)' -p backend=OS -p size=8192,8193,65536 -prof gc
benchmarks/build/install/benchmarks/bin/benchmarks NativeBenchmark.virtualWord -p backend=JDK -prof gc
benchmarks/build/install/benchmarks/bin/benchmarks 'NativeBenchmark.(heap|heapView)$' -p backend=OS -p size=32,8192,8193,65536 -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks 'SharingBenchmark.(bulk|bulkWithSources|scalar)$' -p backend=AUTO -p ownership=SHARED -t 8 -prof gc -wi 4 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks NativeBenchmark.variedHeap -p backend=OS -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks MixedReadBenchmark -t 1 -prof gc -wi 3 -i 5 -f 2
```

Measure construction, report allocation and CPU helper verification separately. `NativeBenchmark.construct` compares the public factories. `ConstructionBenchmark.configured` reuses a validated OS policy and varies statistics and startup checks.

```sh
benchmarks/build/install/benchmarks/bin/benchmarks NativeBenchmark.construct -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks ConstructionBenchmark.configured -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks ConfigurationBenchmark -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks ConstructionBenchmark.configured -p startup=BASIC -p statistics=false -t 8 -prof gc -wi 3 -w 350ms -i 5 -r 450ms -f 2
benchmarks/build/install/benchmarks/bin/benchmarks HealthProbeBenchmark.probe -p backend=OS,JDK -t 1 -prof gc -wi 3 -w 350ms -i 5 -r 450ms -f 3
benchmarks/build/install/benchmarks/bin/benchmarks KotlinAdapterBenchmark -t 1 -prof gc -wi 3 -w 300ms -i 5 -r 400ms -f 2
benchmarks/build/install/benchmarks/bin/benchmarks FallbackBenchmark.construct -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks NativeInitializationBenchmark.discover -f 8
benchmarks/build/install/benchmarks/bin/benchmarks NativeReentryBenchmark.load -f 8
benchmarks/build/install/benchmarks/bin/benchmarks HardwareBenchmark.word -t 1 -prof gc -wi 3 -w 300ms -i 5 -r 400ms -f 2
benchmarks/build/install/benchmarks/bin/benchmarks BoundedIntegerBenchmark.draw -t 1 -prof gc -wi 3 -w 300ms -i 5 -r 400ms -f 2
benchmarks/build/install/benchmarks/bin/benchmarks RandomBenchmark.scalar -p backend=JDK -t 1 -prof gc -wi 4 -w 400ms -i 6 -r 500ms -f 4
benchmarks/build/install/benchmarks/bin/benchmarks SharingBenchmark.scalar -p backend=JDK -t 8 -prof gc -wi 4 -i 6 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks NativeRetryBenchmark.retry -p scenario=missing,unset,empty,whitespace,invalid -f 5
benchmarks/build/install/benchmarks/bin/benchmarks OptionalSelectionBenchmark -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks 'CapabilitiesBenchmark|ReportsBenchmark.(osFillWithSources|mixedSourcesUsed)' -t 1 -prof gc -wi 3 -w 300ms -i 5 -r 400ms -f 2
benchmarks/build/install/benchmarks/bin/benchmarks 'NativeBenchmark.(heapRange|heapBuffer|heapBufferReport|direct)$' -p backend=OS -p size=32,8193 -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks 'NativeBenchmark.(heap|heapRange|heapRangeReport|heapBuffer|direct)$' -p backend=JDK -p size=32,8193 -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks UuidBenchmark -p backend=JDK,OS,AUTO -t 1 -prof gc -wi 3 -i 5 -f 2
JAVA_OPTS="-Djmh.executor=VIRTUAL" benchmarks/build/install/benchmarks/bin/benchmarks UuidBenchmark -p backend=JDK,OS -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks JcaBenchmark -p shared=false -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks JcaBenchmark -p shared=true -t 4 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks RecoveryWindowBenchmark.forcedFallback -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks ReportsBenchmark -t 1 -prof gc -wi 3 -i 5 -f 2
benchmarks/build/install/benchmarks/bin/benchmarks NativeVerificationBenchmark -t 1 -prof gc -wi 3 -i 5 -f 2
```

Compare `NativeBenchmark.heap` with `heapView` to isolate the cost of filling an existing array versus a segment created once over that array. With a shared generator, compare `SharingBenchmark.bulk` and `bulkWithSources` for the cost of reporting contributors. Include `scalar` to check for changes in per-word allocation and throughput.

Use `gc.alloc.rate.norm` to compare heap bytes per operation. `CapabilitiesBenchmark` measures repeated queries after discovery. `ReportsBenchmark.mixedSourcesUsed` reads the contributors from an earlier synthetic mixed fill. `ReportsBenchmark.osFillWithSources` includes a real OS read into a reusable 32-byte array.

Compare `NativeBenchmark.heapRange` and `heapBuffer` for the same unaligned array region. The buffer starts five bytes into the array with its position at eight. Use `heapBufferReport` and `ReportsBenchmark.rangeReport` to include reporting costs. Keep `NativeBenchmark.direct` as a control for buffers without an accessible array.

With `backend=JDK`, compare `heapRangeReport` with `heapRange` at the same size. The 8,193-byte case covers a full copy block and a one-byte tail. `JcaBenchmark` measures `nextBoolean` (`flag`), `nextFloat` (`fraction`), `nextInt` (`integer`), `nextInt(33)` (`bounded`), `nextLong` (`word`), `nextDouble` (`unit`), `nextGaussian` (`gaussian`), a 32-byte fill (`array`), supplemental long seeds (`seedLong`) and successful explicit reseeds with and without parameters. The OS-supplemented factory generator is worker-local with `shared=false` and shared across workers with `shared=true`. Each worker always has a private output array. The provider tests exercise failure and recovery separately.

`ConfigurationBenchmark.snapshot` measures validation of the default source list without selecting a generator. `ConfigurationBenchmark.prefer` includes selection and startup sampling for a custom OS-first order. Check the selected backend when comparing machines because this factory permits JDK fallback.

`RecoveryWindowBenchmark.forcedFallback` uses synthetic readers and a fixed 16-byte allowance to open a window every two scalar reads. Compare allocation per operation there, then check real CPU performance with `SharingBenchmark` and `backend=AUTO`.

Compare the same `ConstructionBenchmark.configured` policy with one and eight workers to measure contention on resolved factory lookups. `HealthProbeBenchmark.probe` measures complete OS and JDK health checks on a platform thread, including report creation. The GC profiler excludes native storage. Tests cover virtual threads, nested probes and failures separately.

`UuidBenchmark` measures steady-state UUID generation with one generator per worker. Use the JMH virtual executor to measure calls on a virtual worker without timing thread creation. Check the selected source and worker type in the output. To measure a specific hardware source, supply its name, such as `-p backend=RDRAND`, on a machine that supports it. The GC profiler excludes native storage.

`KotlinAdapterBenchmark` measures unbounded OS and JDK doubles (`osDouble`, `jdkDouble`) and JDK doubles from −11 inclusive to 12 exclusive (`boundedDouble`). It also compares successful 32-byte OS fills through Kotlin's allocating overload, the underlying Java `bytes` method and a reused Kotlin destination. The adapter cleanup tests inject a partial write to verify failure handling outside the timed path.

Use `FallbackBenchmark.construct` to measure selection when native access is disabled. It sets its own fork arguments and verifies that AUTO and FAST reach the JDK after the expected rejections. Keep forking enabled. `NativeInitializationBenchmark.discover` takes one cold discovery sample per fresh JVM. Keep its default zero warmups and single iteration. This includes verification, extraction and linking. Process startup and shutdown are excluded.

`NativeReentryBenchmark.load` compares plain and recursive status lookups through the same isolated class loader. Keep one cold sample per fork. Verify that the logs show one library read in both modes, plus one probe read on Windows ARM64. Compare timings within this benchmark because its loader differs from the default loader.

`HardwareBenchmark.word` measures warmed direct hardware calls. It requires RDRAND on x86-64 or RNDR on AArch64 and native access. Use `CpuReentryTest` to exercise recursive and concurrent first access separately.

`BoundedIntegerBenchmark.draw` uses a JDK generator per worker and reuses each exclusive upper bound. Compare both throughput and `gc.alloc.rate.norm` for the same bound. The `2^256` case accepts every candidate. The `2^4095+1` case rejects about half and exercises reuse of the 512-byte buffer across retries.

Use `RandomBenchmark.scalar` with `backend=JDK` for steady-state heap-word throughput. Compare the JDK modes in `SharingBenchmark.scalar` to distinguish provider contention from per-worker throughput. The GC profiler excludes direct memory. The isolated `jdkPlatformWordsNeedNoDirectMemory` regression test occupies the direct memory budget before a fresh worker draws its first word.

`NativeRetryBenchmark.retry` measures one successful retry per fresh JVM. Setup induces the selected temporary directory failure and restores the fork's original property before timing. Keep the default single worker, zero warmups and single iteration.

`OptionalSelectionBenchmark.unavailable` measures a cached rejection for an instruction from an incompatible architecture. Compare `available` and `strict` for the cost of selecting a working OS source including startup sampling. Use `-prof gc` to compare allocations. These measurements cover selection only. Compare first-choice construction with `NativeBenchmark.construct` to see the effect of sharing immutable reports.

`ReportsBenchmark` measures empty reports, 256-byte OS fills with reports and snapshots of two synthetic source counters. The counters are initialized before measurement. `NativeVerificationBenchmark` reads a packaged resource and validates its size and digest. It omits extraction and linking. Repeated verification measures warmed resource access. Normal CPU discovery verifies once per class loader.

Use `SharingBenchmark` to compare `SHARED` with `PER_WORKER` for single words and 256-byte blocks. The buffers are always thread-local. Different generator ownership also changes recovery windows and can affect source mix. `NativeBenchmark.virtualWord` includes virtual thread startup and scheduling. The GC profiler measures heap allocation and excludes native storage.

Compare `gc.alloc.rate.norm` in bytes per operation. `NativeBenchmark.variedHeap` cycles through 32 slice lengths on a reusable array. `MixedReadBenchmark` exercises JDK slices with and without a scalar draw. Compare `blockTailAndWord` with `blockAndTail` to isolate the cost of adding a word to a 16,383-byte fill. `alternatingSliceAndWord` alternates between 8,191 and 8,192 bytes before each word.

`RandomBenchmark` compares `AUTO`, `FAST`, `OS`, `JDK`, the default `SecureRandom` (`SECURE`) and Bouncy Castle LTS (`BC`). Select a supported CPU instruction by name with `-p backend=RDRAND`. To compare a local HWRand or other JCA provider with a public zero-argument constructor, add `-PhwrandJar=/path/to/provider.jar` at installation. Run `RandomBenchmark` with `-p backend=EXTERNAL` and pass its fully qualified provider class and algorithm with `-jvmArgsAppend "-Dbench.provider=... -Dbench.algorithm=..."`. Supply the provider's required dependencies and native libraries separately.

Throughput measurements do not establish unpredictability.

## Publishing

The four artifacts share the version in `gradle.properties`. The native build project, benchmarks, examples and `api-verification` tool are excluded from Maven publishing.

1. Check the version, developer, SCM and license values. Run the tests and inspect the local staging repository and documentation JARs.
2. For a release only, place the ASCII-armored signing key in `private-key.asc` at the root. Supply `PASSPHRASE`, `USERNAME_TOKEN` and `PASSWORD_TOKEN` via the environment or an ignored `.env` following [.env.example](.env.example). Keep secrets out of shell arguments and source control.
3. Build the local Central bundle with `./gradlew --no-configuration-cache nmcpZipAggregation`. Inspect `build/nmcp/zip/aggregation.zip` for the four coordinates, source JARs, three Javadoc JARs, two additional Dokka JARs, signatures and checksums. With no key this can produce an unsigned test bundle.
4. When ready to upload, run `./gradlew --no-configuration-cache publishAggregationToCentralPortal`. The configured `USER_MANAGED` strategy leaves final release approval to the publisher in the Central Portal.

The CI workflow only builds, tests and stages locally. It has no Maven Central credentials or publishing step.
