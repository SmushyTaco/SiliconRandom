# Module silicon-random

Generate random values from the CPU, operating system or JDK. Start with `SiliconRandom.auto()`, or use `SiliconRandom.require(source)` when the source is mandatory.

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
