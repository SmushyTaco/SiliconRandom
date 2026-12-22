# Module silicon-random

Generate random values from the CPU, operating system or JDK. Start with `SiliconRandom.auto()`, or use `SiliconRandom.require(source)` when the source is mandatory.

Inspect `Source.info().failureReason()` for discovery failures or `selectionReport().attempts()` for reader and startup failures. Each rejected attempt carries a structured `Failure` with its operation stage, machine-readable reason and diagnostic. The reason determines CPU rediscovery eligibility. A successful candidate has an empty failure. When multiple candidates all fail, inspect `NoAvailableSourceException.attempts()` in preference order. Catch `SourceException` for a single affected source.

Use `SiliconRandom.builder().startupCheck(StartupCheck.BASIC).configuration()` to build an immutable policy. A live `probe()` reports operational health separately. Ordinary hardware misses contribute to `failedReads()`. Backend exceptions populate `HealthReport.failure()` with stage `HEALTH_PROBE`.

```java
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.report.GenerationReport;

var rng = SiliconRandom.auto();
var bytes = new byte[32];
GenerationReport report = rng.generate(bytes);
var bytesBySource = report.bytesBySource();
```

Use Java 25 or later. To access native sources, launch with `--enable-native-access=ALL-UNNAMED` on the class path or `--enable-native-access=com.smushytaco.siliconrandom` on the module path.

Record components appear under **Parameters**. Each has a Java accessor of the same name, such as `report.bytesBySource()`.
