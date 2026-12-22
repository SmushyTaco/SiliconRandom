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

package com.smushytaco.siliconrandom.bench.adapters;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.kotlin.ExtensionsKt;
import kotlin.random.Random;
import org.openjdk.jmh.annotations.*;

import java.util.concurrent.TimeUnit;

/** Measures Kotlin double draws on the OS and JDK backends and compares array fills. */
@State(Scope.Thread)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.SECONDS)
public class KotlinAdapterBenchmark {
    private final SiliconRandom generator = SiliconRandom.os();
    private final Random adapter = ExtensionsKt.asKotlinRandom(generator);
    private final Random jdkAdapter = ExtensionsKt.asKotlinRandom(SiliconRandom.jdk());
    private final byte[] destination = new byte[32];

    /** Creates the adapters and reusable array for this worker. */
    public KotlinAdapterBenchmark() {}

    /** {@return a uniform double using the native operating system backend} */
    @Benchmark
    public double osDouble() {
        return adapter.nextDouble();
    }

    /** {@return a uniform double using the JDK backend} */
    @Benchmark
    public double jdkDouble() {
        return jdkAdapter.nextDouble();
    }

    /** {@return a JDK-backed double from -11 inclusive to 12 exclusive} */
    @Benchmark
    public double boundedDouble() {
        return jdkAdapter.nextDouble(-11.0, 12.0);
    }

    /** {@return a new 32-byte array from Kotlin's allocating overload} */
    @Benchmark
    public byte[] allocating() {
        return adapter.nextBytes(destination.length);
    }

    /** {@return a new 32-byte array from the underlying Java generator} */
    @Benchmark
    public byte[] core() {
        return generator.bytes(destination.length);
    }

    /** {@return the worker's existing array after a Kotlin adapter fill} */
    @Benchmark
    public byte[] callerOwned() {
        return adapter.nextBytes(destination);
    }
}
