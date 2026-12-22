# SiliconRandom

SiliconRandom gives Java and Kotlin applications direct access to CPU random-number instructions, native operating system randomness and the JDK's DRBG. Choose a source, inspect what the machine supports, or define a fallback order. Each generator reports its startup selection and the sources that actually supplied bytes.

```java
import com.smushytaco.siliconrandom.SiliconRandom;

var rng = SiliconRandom.auto();
var source = rng.source();
int roll = rng.nextInt(1, 7);
byte[] payload = rng.bytes(32);
```

**Requires JDK 25 or later.** The core implements `java.util.random.RandomGenerator`. The Kotlin extensions, JCA provider and benchmarks are separate modules.

[API reference for the latest published release](https://smushytaco.github.io/SiliconRandom/) · [Build the documentation locally](CONTRIBUTING.md#api-documentation)

## Install

The project is configured for version `1.0.0`. Before a Central release, run `./gradlew publishToMavenLocal` in this checkout and add `mavenLocal()` to your consuming build. The coordinates are the same in either repository.

```kotlin
dependencies {
    implementation(platform("com.smushytaco:silicon-random-bom:1.0.0"))
    implementation("com.smushytaco:silicon-random")
    // Optional
    implementation("com.smushytaco:silicon-random-kotlin")
    implementation("com.smushytaco:silicon-random-jca")
}
```

For Maven, use `com.smushytaco:silicon-random:1.0.0` directly or import the BOM with `type=pom` and `scope=import` in dependency management. Published Java packages and modules use JSpecify `@NullMarked`. Nullable Java contracts are explicit. Missing values in the core API use `Optional` or `OptionalLong`.

Enable native access when launching the JVM.

| Deployment | JVM argument |
| --- | --- |
| Class path | `--enable-native-access=ALL-UNNAMED` |
| Module path | `--enable-native-access=com.smushytaco.siliconrandom` |

On the class path the flag grants access to all unnamed modules. Use the module path to narrow the grant. Without permission, `auto()` and `fast()` can use the JDK and explicit native requests report why they failed.

### Java modules

All three library JARs have explicit JPMS descriptors. Add the modules your application uses to its `module-info.java`.

| API | Declaration | Also makes readable |
| --- | --- | --- |
| Core | `requires com.smushytaco.siliconrandom;` | — |
| Kotlin extensions | `requires com.smushytaco.siliconrandom.kotlin;` | Core and `kotlin.stdlib` |
| JCA provider | `requires com.smushytaco.siliconrandom.jca;` | Core |

Include the core JAR and, for Kotlin, the Kotlin standard library on the module path. A named consumer using `ServiceLoader` to find the JCA provider must declare `uses java.security.Provider;`. Discovery leaves the JVM's global provider order unchanged.

For a custom runtime, include the application module and its dependencies on the `jlink` module path. Include the JCA module in the module graph if you use its provider. JSpecify is optional at runtime. Add `jdk.jfr` to the linked modules if you need Flight Recorder events. The native access flag still applies to the linked launcher.

## API packages

The core module exports six packages under `com.smushytaco.siliconrandom`. Java and Kotlin wildcard imports cover only the named package. If you used a pre-release build, update imports for moved types and recompile.

| Package | Contents |
| --- | --- |
| `com.smushytaco.siliconrandom` | `SiliconRandom`, `Hardware`, `Capabilities`, `Source` and `SourceType` |
| `.config` | Generator settings, retry strategies, startup checks and recovery policies |
| `.exception` | Selection and generation failures rooted at `SiliconRandomException` |
| `.listener` | `RandomListener` callbacks |
| `.platform` | Architecture, operating system, source availability and backend details |
| `.report` | Generation, selection, health and statistics snapshots |

The optional JCA provider and Kotlin extensions keep their existing `.jca` and `.kotlin` packages. Packages under `.internal` are implementation details.

## Pick the right source

| Factory | Startup preference |
| --- | --- |
| `auto()` | RDSEED, RNDRRS, RDRAND, RNDR, OS, JDK in that order |
| `hardware()` | RDSEED, RNDRRS, RDRAND, RNDR in that order |
| `freshEntropy()` | RDSEED or RNDRRS only |
| `fast()` | RDRAND, RNDR, OS, JDK in that order |
| `os()` | Native operating system service only |
| `jdk()` | SUN provider's DRBG only |
| `require(Source.RDSEED)` | Exactly one source or a typed exception |
| `tryCreate(Source.RDSEED)` | An empty optional if selection or the startup read fails |
| `prefer(Source.RDSEED, Source.OS)` | Only the listed candidates, in order |

Use `SiliconRandom.auto()` to prefer fresh entropy and `SiliconRandom.freshEntropy()` to require it. During a temporary stall, `auto()` and `hardware()` can mix output from two CPU instructions in one request. RDSEED returns conditioned physical entropy. RNDRRS requests a fresh reseed of the Arm hardware generator before it produces a value. RDRAND and RNDR return pseudorandom output without requiring a new seed for every read. No API here exposes raw physical noise or measures its entropy.

For sustained output, `SiliconRandom.fast()` skips RDSEED and RNDRRS. This is a fixed preference order. Actual throughput depends on your machine. To customize the retry limits while keeping this order, use `SiliconRandom.builder().fast().maxRetries(32).build()`. Call `rng.source()` to see the startup selection.

**For cryptographic keys and tokens**, use the platform's `SecureRandom` or an independently reviewed provider that meets your requirements. Direct hardware access depends on the processor, firmware and hypervisor. This project has no independent security audit or FIPS validation. See [security and failure behavior](SECURITY.md).

## Java

This example uses the application's SLF4J logger for diagnostics. SiliconRandom itself has no logging dependency.

```java
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.config.RetryStrategy;
import com.smushytaco.siliconrandom.report.GenerationReport;
import org.slf4j.LoggerFactory;
import java.nio.ByteBuffer;
import java.time.Duration;

var logger = LoggerFactory.getLogger("example");
var rng = SiliconRandom.builder()
        .dynamicFallback(true)
        .maxRetries(128)
        .retryStrategy(RetryStrategy.ADAPTIVE)
        .retryTimeout(Duration.ofMillis(250))
        .statistics(true)
        .build();

logger.info("Selection = {}", rng.selectionReport());
var data = new byte[1024];
GenerationReport report = rng.generate(data);
logger.info("Bytes by source = {}", report.bytesBySource());
logger.info("Generation time = {}", report.generationTime());
var id = rng.nextUUID();
var block = ByteBuffer.allocateDirect(4096);
rng.nextBytes(block);
block.flip();
logger.info("Statistics = {}", rng.statistics());
```

Generators are thread-safe. Builders and caller-owned buffers need their own synchronization. Use `builder.configuration()` to capture an immutable policy, then `SiliconRandom.create(config)` to reuse it. Listeners belong to the builder and are excluded from the saved policy.

- Fill arrays, array slices, heap or direct `ByteBuffer` objects and writable `MemorySegment` regions. Successful buffer fills advance the position to the limit. Even empty segments must be writable, live and accessible to the calling thread. Valid empty fills skip the source and leave statistics unchanged.
- Generate version 4 UUIDs, unsigned byte, short and int values, and arbitrary-width `BigInteger` values. Each `nextUUID()` draws 16 bytes. Statistics count one request for the JDK backend or OS reads on platform threads, and two for hardware or OS reads on virtual threads. Java bounds use an inclusive origin and an exclusive upper limit. Standard scalar, Gaussian and stream methods come from `RandomGenerator`.
- Inspect `SiliconRandom.capabilities()`, `Source.RDSEED.info()`, `rng.selectionReport()` and `rng.probe()`. Discovery is cached. A live probe performs up to 16 reads of the preferred source without triggering fallback or recovery. A backend error ends the probe with `FAILED` even after successful reads. Temporary misses mixed with successes yield `DEGRADED`. A probe with no successes yields `FAILED`.
- Use `Hardware.tryRdseed()`, `tryRdrand()`, `tryRndr()` or `tryRndrrs()` for one attempt. Temporary unavailability gives an empty result. Unsupported instructions raise `SourceUnavailableException`. The corresponding methods without `try` retry within the default limits.

### Per-request reports

Use `generate(...)` with a byte array, array slice, writable `ByteBuffer` or `MemorySegment`. The returned `GenerationReport` records completed bytes by source, hardware attempts and retries, fallback and recovery counts, and elapsed time. `report.bytesFrom(Source.RDSEED)` returns zero when the source did not contribute. This works with cumulative statistics disabled and includes only the current call. Reports contain no output values.

You can pass the same immutable `RandomConfig` to `SiliconRandom.create()` repeatedly. Each generator performs its own configured startup checks and has independent recovery state. Statistics counters are allocated only when enabled. Per-request generation reports work either way.

Backends initialize on demand. When discovery has already ruled out a candidate, selection reuses its diagnostic without throwing an exception for that step. The selection report and listener still show rejected candidates in order. Generators that select the same first choice share an immutable startup report. Each generator still runs its configured checks and listener callbacks. If every candidate fails, the exception includes the individual failures in that order. A pinned source throws its own specific exception.

Selecting the JDK alone skips OS binding and CPU library extraction. JDK and OS generators can initialize while another thread loads the CPU helper. Each lookup uses a published result that pairs the source status with its reader factory. Asking for all available sources initializes all applicable backends. Each generator that selects `Source.JDK` uses an independent SUN DRBG. Reuse a generator for repeated calls. For frequent scalar draws with `auto()` or the JDK backend, benchmark one generator per long-lived worker. Each instance has its own source state and statistics. Keep one shared generator when callers need the same recovery window. Batching small draws can also reduce contention.

Native backends reuse up to 8 KiB of wiped staging memory per platform thread for heap output, including larger fills processed in chunks. For writable array-backed `ByteBuffer` instances, `nextBytes` and `generate` use the backing array directly and respect the slice offset, position and limit. A reused direct buffer avoids staging when the consumer can use it directly.

The JDK backend fills whole byte arrays directly. For partial arrays and writable heap buffer slices it copies only the requested range, without creating memory segment views. JDK scalar draws such as `nextLong()` fill an eight-byte heap array directly, without reserving a native word. A JDK health probe uses one such array for the entire probe and clears it even if a read fails. Each platform thread can reuse that array. For slices and direct buffers, it can also reuse two arrays of up to 8 KiB each and an eight-byte copy buffer. The library clears borrowed storage after use, including on failure. Nested draws use separate storage. Virtual threads use temporary arrays without caching them.

### Temporary fallback and recovery

`auto()` and `hardware()` enable dynamic fallback by default. When RDSEED temporarily has no seed ready, RDRAND can supply the next bytes. On Arm the corresponding pair is RNDRRS and RNDR. The generator keeps any completed prefix. It never switches to the OS, the JDK or another architecture during a request.

By default, during a sustained stall the generator checks the preferred instruction again after 8 bytes of fallback output, doubling that interval up to 4 KiB on repeated misses. It also checks on the next read after 1 ms has elapsed since the last miss. Successful reads contribute their bytes immediately. Recovery checks run during generation. Concurrent native reads can overlap, with shared transitions recorded in batch completion order.

To change the recovery schedule, use positive multiples of eight for the byte intervals and a positive duration.

```java
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.config.RecoveryPolicy;
import com.smushytaco.siliconrandom.config.StartupCheck;
import java.time.Duration;

var policy = RecoveryPolicy.builder()
        .initialBytes(16)
        .maximumBytes(2048)
        .maximumDelay(Duration.ofMillis(2))
        .build();
var checked = SiliconRandom.builder()
        .recoveryPolicy(policy)
        .startupCheck(StartupCheck.EXTENDED)
        .build();
```

- Set `builder.dynamicFallback(false)` to keep the startup selection fixed. In the Kotlin DSL, set `dynamicFallback = false`.
- `freshEntropy()`, `fast()`, `require(...)`, `prefer(...)` and explicit `sources(...)` lists stay fixed after selection by default. A custom builder can opt in with `dynamicFallback(true)` if it names both instructions with the preferred one first. The setting never adds a source.
- `source()`, `usedFallback()` and `selectionReport()` describe startup. If a preferred instruction stalls during the basic startup probe and its partner is selected, the generator can still recover. `preferredSource()` identifies the recovery target and `activeSource()` is a snapshot shared by all callers.
- `sourcesUsed()` lists contributors to completed requests. `nextBytesWithSources(byte[])` returns the exact set for one fill even when threads share the generator. Neither requires statistics.

### Failure and retry semantics

The default `StartupCheck.BASIC` requires one successful word per selected candidate. `NONE` skips startup reads. `EXTENDED` requires 16 successful 64-bit reads and rejects four consecutive identical words. It also checks a potential fallback partner before enabling it. A candidate that fails the extended check stays excluded for this generator. An exclusive request fails if its candidate fails. These checks detect operational problems and cannot certify entropy quality.

If the paired instruction is unavailable, the generator retries the preferred instruction. When both stall, normal retries apply. The default is 256 retries per uninterrupted stall with a 500 ms budget. Progress resets both limits. A retry round can check both instructions. An immediate preferred-source recheck within a round adds hardware attempts without consuming another retry. Time spent in retry, fallback and recovery callbacks after a stall is detected counts toward its budget. The generator checks the deadline again before retrying. These limits cannot interrupt a running callback or blocking OS call and do not impose an overall request deadline. Choose `IMMEDIATE`, `SPIN_WAIT`, `YIELD`, `BACKOFF` or `ADAPTIVE`. With `maxRetries(0)` an eligible partner still gets one attempt before a stall fails.

Linux and FreeBSD reads preserve any completed prefix across signals and allow up to 256 consecutive interruptions without progress. `NativeRandomException` exposes the OS function and native error code through `operation()` and `errorCode()`. Hardware exceptions and invalid byte counts propagate. Discard the entire destination after a failed fill because it may contain partial output. If Java's `bytes(length)` or Kotlin's `asKotlinRandom().nextBytes(size)` fails during generation, the library clears the array it allocated.

For repeated fills, reuse a byte array with `nextBytes` or `nextBytesWithSources`. Native backends copy completed batches directly into the requested array range, including when you use `generate` for a detailed report. Platform threads can reuse fallback bookkeeping across fills. Nested calls and virtual threads use separate state.

A `RandomListener` receives synchronous selection, rejection, retry and failure callbacks. `onSourceUnavailable(info)` also reports a rejected fallback partner even when the primary source succeeds. `onFallback(preferred, fallback)` and `onRecovery(fallback, preferred)` report runtime transitions. Callbacks from concurrent requests may overlap. Keep them short and thread-safe. Nested requests use separate temporary buffers. Guard against unbounded recursion and use a separate destination for each nested fill. Exceptions propagate. If `onFailure` throws a different exception, the original failure is attached as a suppressed exception when possible.

With `statistics(true)`, `statistics().bytesBySource()` counts completed bytes per source. `fallbackEvents()` and `recoveryEvents()` count backend transitions. Both changes in a mixed batch are recorded before callbacks run, even when a listener interrupts notification. Statistics also cover requests, hardware attempts, retries, terminal failures and cumulative execution time. An aborted generation counts as a failed request even if a callback threw. Hardware attempts include counts returned before an error. A read that throws before reporting its count contributes no attempts. Concurrent snapshots are approximate.

### Optional Java Flight Recorder events

Events are disabled by default. On a JVM with JFR, enable the desired event names on a recording before creating a generator. Applications using JPMS can add `requires jdk.jfr;` to their own descriptor when recording programmatically.

```java
import com.smushytaco.siliconrandom.SiliconRandom;
import java.time.Duration;

try (var recording = new jdk.jfr.Recording()) {
    String prefix = "com.smushytaco.siliconrandom.";
    recording.enable(prefix + "Selection");
    recording.enable(prefix + "Transition");
    recording.enable(prefix + "RetryStall");
    recording.enable(prefix + "Failure");
    recording.enable(prefix + "Generation").withThreshold(Duration.ofMillis(1));
    recording.start();
    SiliconRandom.auto().bytes(4096);
    recording.stop();
    recording.dump(java.nio.file.Path.of("silicon-random.jfr"));
}
```

`Transition` identifies both fallback and recovery. `RetryStall` fires at the sixteenth retry of an uninterrupted stall. `Generation` reports elapsed time, the preferred source, requested size and success. `Failure` records the source and exception type. No generated values or exception messages are included. JFR support is optional even in a reduced runtime image.

## Kotlin

```kotlin
import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.config.RecoveryPolicy
import com.smushytaco.siliconrandom.config.StartupCheck
import com.smushytaco.siliconrandom.kotlin.*
import kotlin.time.Duration.Companion.milliseconds

val rng = siliconRandom {
    dynamicFallback = true
    recoveryPolicy = RecoveryPolicy.builder().initialBytes(16).build()
    startupCheck = StartupCheck.EXTENDED
    retryTimeout = 200.milliseconds
    statistics = true
}
val report = rng.generate(ByteArray(1024))
val die = rng.nextInt(1..6)
val value = rng.nextUInt(10u..100u)
val order = listOf("Ada", "Lin", "Sam").shuffled(rng.asKotlinRandom())
val optionalHardware = Source.RDSEED.createOrNull()
```

Run the [Java example](examples/src/main/java/com/smushytaco/siliconrandom/examples/Inspect.java) with `./gradlew :examples:runInspect` or the [Kotlin example](examples/src/main/kotlin/com/smushytaco/siliconrandom/examples/Roll.kt) with `./gradlew :examples:runRoll`. Both tasks enable native access.

The Kotlin module uses explicit API mode and strict JSpecify interpretation. Each `asKotlinRandom().nextDouble()` sample uses one eight-byte core request, including calls with bounds.

## JCA

```java
import com.smushytaco.siliconrandom.jca.*;
import java.security.SecureRandom;

SecureRandom rng = SiliconSecureRandom.create();
SecureRandom viaJca = SecureRandom.getInstance("SiliconDRBG", new SiliconRandomProvider());
```

The optional provider lets the SUN DRBG self-seed before supplying 32 bytes from the selected source. The default supplement follows the same fresh entropy preference as `auto()`. Use `SiliconSecureRandom.create(RandomConfig.fast())` to choose the bulk generation policy for the supplement. It supplements again on explicit reseed. `hardwareSeeded()` requires a CPU supplement and `osSeeded()` requires the native OS. `generateSeed` delegates to the JDK. The provider can be used directly without changing JVM-wide provider order. If your application installs SiliconRandom as its first provider, native helper extraction also works during the first call to `Files.createTempDirectory`. The loader chooses directory names independently of the default provider.

An explicit reseed propagates the original error if the JDK throws `ProviderException` or if the adapter fails to collect or apply supplemental input. Invalid parameters and unsupported reseed operations leave the previous state unchanged. The provider then rejects byte requests and `generateSeed` with `ProviderException` for every caller. Repair the source and call `reseed()` again, or create a new instance. Calling `setSeed()` alone cannot restore output.

Use the `SiliconSecureRandom` factories when every Gaussian draw must respect this guard. Their `nextGaussian()` draws fresh input on each call. Their `nextLong()` and `nextDouble()` each make one eight-byte provider request. The factories clear temporary scalar buffers after each request, including failures and rejected bounded integer candidates. The generic `SecureRandom.getInstance(...)` wrapper can return a cached Gaussian sample without consulting the provider. Discard that wrapper after a failed reseed if you require strict recovery.

## Platforms and development

Building from source requires JDK 25 and Clang with LLVM LLD on PATH. Gradle cross-compiles all targets automatically. The core JAR bundles eight small [native libraries](silicon-random-native/src/random.c) and a [Windows ARM64 probe](silicon-random-native/src/windows-probe.c). It uses Java FFM and requires no separate native installation. Users of the published JAR need no C compiler.

Before extracting a CPU helper, SiliconRandom checks its exact length and SHA-256 against values compiled into the core. Check `Source.info()` or the selection report for the reason a CPU source was skipped.

- `NATIVE_INTEGRITY_FAILED` means the ZIP entry was corrupt or truncated, or the helper failed size or SHA-256 verification.
- `NATIVE_LIBRARY_MISSING` means the helper was missing or could not be loaded or linked.
- `NATIVE_IO_FAILED` means another I/O error prevented reading or staging the helper.

A pinned CPU source throws `NativeLibraryIntegrityException` for verification failures and its superclass `NativeLibraryLoadException` for the other two cases. When an I/O exception is available, `getCause()` returns it. Automatic selection can continue with another permitted source. If verification fails, check the artifact and classpath for damaged or duplicate resources.

If a custom class loader asks for CPU capabilities while supplying the helper on the same thread, pending instructions temporarily report `UNKNOWN`. A strict request fails with `SourceUnavailableException`, and selection can continue to a permitted alternative. The original lookup alone publishes the final result. Snapshots taken during that callback retain the temporary status.

### Recovering after a temporary I/O failure

CPU discovery caches failures. An unset, blank or invalid `java.io.tmpdir` produces `NATIVE_IO_FAILED` before extraction. After restoring a trusted, writable temporary directory, Java and Kotlin callers can explicitly retry discovery.

```java
import com.smushytaco.siliconrandom.SiliconRandom;

var capabilities = SiliconRandom.capabilities();
if (capabilities.retryCpuDiscovery()) {
    var availableSources = capabilities.hardwareSources();
}
```

Only the call that successfully loads the helper returns `true`. A failed or ineligible call returns `false`, as does a concurrent call while a retry is underway. Check `Source.info()` for the current diagnostic. Loading the helper does not guarantee a specific CPU instruction is available. Create a new generator to use the updated capabilities. Existing generators and previously returned snapshots stay unchanged.

`SiliconRandom.tryCreate(source)` and Kotlin's `source.createOrNull()` return immediately for a cached rejection. Available sources still undergo startup sampling. Use `SiliconRandom.require(source)` for a specific exception when selection fails.

### Native backends

Java calls the operating system functions directly through FFM in [NativeAccess.java](silicon-random/src/main/java/com/smushytaco/siliconrandom/internal/ffm/NativeAccess.java). The CPU instructions have no portable function names to link to. The `silicon-random-native` build project turns a small C helper with inline assembly into shared libraries providing `sr_features` for CPU detection and `sr_fill` for instruction reads. Java handles source selection, retry limits and error reporting.

| OS | CPU targets | Native OS service |
| --- | --- | --- |
| Windows | x86-64, ARM64 | BCryptGenRandom |
| Linux | x86-64, ARM64 | getrandom |
| macOS | x86-64, ARM64 | SecRandomCopyBytes |
| FreeBSD | x86-64, ARM64 | getrandom |

An architecture target indicates a bundled binary. Instruction availability depends on what the host exposes. CI runs JUnit on all eight targets. FreeBSD uses x86-64 and ARM64 virtual machines, with ARM64 emulated. The tests require the native library and OS randomness service on every target. They exercise CPU instructions when the guest exposes them and check rejection otherwise.

On Windows ARM64, first CPU discovery launches a verified native probe in a separate process. It checks `RNDR` and `RNDRRS` independently across Windows processor groups. Only instructions supported by every logical processor are enabled. A blocked launch, crash, five-second timeout, incomplete coverage or spare CPU hot-add capacity disables direct hardware sources. In that case `auto()` prefers `BCryptGenRandom`, then the JDK.

Discovery caches the result. Subsequent hardware reads use the DLL directly. Choosing `os()` or `jdk()` alone never launches the probe.

See [building, tests, benchmarks and releases](CONTRIBUTING.md) for toolchain setup, JUnit 6, JMH and Maven Central publishing.

[Apache License 2.0](LICENSE)
