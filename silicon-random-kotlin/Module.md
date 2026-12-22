# Module silicon-random-kotlin

Configure a generator with the Kotlin DSL, sample ranges and unsigned values, or adapt a generator to `kotlin.random.Random`.

A named application can declare `requires com.smushytaco.siliconrandom.kotlin;`. The extensions module makes the core and `kotlin.stdlib` readable transitively. Native access belongs to `com.smushytaco.siliconrandom`, where the foreign calls are made.

Use `SiliconRandom.jdk().asKotlinRandom()` for a JDK-backed adapter. Scalar draws use a cleared heap buffer without reserving a native word. Reuse the adapter for repeated draws.

JDK and OS generators can initialize independently while the CPU helper loads. A JDK health probe uses one heap buffer for up to sixteen samples, clears it on exit and leaves generation statistics unchanged.

If a custom loader queries CPU capabilities during its own initial helper lookup, pending instructions temporarily report `Availability.UNKNOWN`. A nested instruction read such as `Hardware.tryRdrand()` throws `SourceUnavailableException` while that instruction is pending. The original lookup publishes the final result.

For a bounded `java.math.BigInteger`, call `rng.nextBigInteger(bound)` on the generator itself. The upper bound is exclusive. Passing `BigInteger.ONE` returns zero without drawing any bytes.

After repairing a temporary CPU helper I/O failure, call `SiliconRandom.capabilities().retryCpuDiscovery()` and construct a new generator to use the updated capabilities.

```kotlin
import com.smushytaco.siliconrandom.kotlin.*

val rng = siliconRandom { statistics = true }
val roll = rng.nextInt(1..6)
val shuffled = listOf("Ada", "Lin", "Sam").shuffled(rng.asKotlinRandom())
```
