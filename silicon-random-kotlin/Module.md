# Module silicon-random-kotlin

Configure a generator with the Kotlin DSL, sample ranges and unsigned values, or adapt a generator to `kotlin.random.Random`.

A named application can declare `requires com.smushytaco.siliconrandom.kotlin;`. The extensions module makes the core and `kotlin.stdlib` readable transitively. Native access belongs to `com.smushytaco.siliconrandom`, where the foreign calls are made.

Use `SiliconRandom.jdk().asKotlinRandom()` for a JDK-backed adapter. Scalar draws use a cleared heap buffer without reserving a native word. Reuse the adapter for repeated draws.

JDK and OS generators can initialize independently while the CPU helper loads. A JDK health probe uses one heap buffer for up to sixteen samples, clears it on exit and leaves generation statistics unchanged.

If a custom loader queries CPU capabilities during its own initial helper lookup, pending instructions temporarily report `Availability.UNKNOWN`. A nested instruction read such as `Hardware.tryRdrand()` throws `SourceUnavailableException` while that instruction is pending. The original lookup publishes the final result.

For a bounded `java.math.BigInteger`, call `rng.nextBigInteger(bound)` on the generator itself. The upper bound is exclusive. Passing `BigInteger.ONE` returns zero without drawing any bytes.

After resolving a CPU helper I/O failure or an inconclusive Windows ARM64 probe, call `SiliconRandom.capabilities().retryCpuDiscovery()` and construct a new generator to use the updated capabilities.

The `backend` and `nativeWordSize` properties are available on both `Source` and `SourceInfo`. The word size is measured in bits and is zero for byte-oriented sources.

Import `com.smushytaco.siliconrandom.kotlin.*` to read `failureOrNull`, `failureStageOrNull`, `failureReasonOrNull` and `diagnosticOrNull` on a source snapshot, selection attempt or health report. Hardware misses alone leave these properties null, so also inspect the health report’s `status`. On a source snapshot, selection attempt or failure, `retryable` indicates eligibility for explicit CPU rediscovery. Health reports describe runtime sampling through `status` and `failureOrNull`. Exceptions expose non-null `failure`, `failureStage` and `failureReason` properties. A `SourceException` identifies its `source`. Use `hasRetryableFailure` and `hasIntegrityFailure` on exceptions to check all rejected candidates. A `NoAvailableSourceException` exposes all rejected `attempts` in order. For a failed startup sample, `failureStageOrNull` is `FailureStage.STARTUP_PROBE` and `failureReasonOrNull` gives the specific cause, such as `FailureReason.RETRY_LIMIT_EXCEEDED`.

```kotlin
import com.smushytaco.siliconrandom.kotlin.*

val rng = siliconRandom { statistics = true }
val roll = rng.nextInt(1..6)
val shuffled = listOf("Ada", "Lin", "Sam").shuffled(rng.asKotlinRandom())
```
