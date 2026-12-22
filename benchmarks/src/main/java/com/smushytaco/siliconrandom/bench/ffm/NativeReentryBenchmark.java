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

package com.smushytaco.siliconrandom.bench.ffm;

import com.smushytaco.siliconrandom.SiliconRandom;
import org.jspecify.annotations.Nullable;
import org.openjdk.jmh.annotations.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.concurrent.TimeUnit;

/**
 * Measures first CPU discovery through an isolated resource loader. Both modes use the same
 * lookup path. The recursive mode makes one status query inside the first helper lookup.
 * Run one sample per fork with native access enabled.
 */
@State(Scope.Benchmark)
@Fork(5)
@Threads(1)
@Warmup(iterations = 0)
@Measurement(iterations = 1, batchSize = 1)
@BenchmarkMode(Mode.SingleShotTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
public class NativeReentryBenchmark {
    private static final Logger LOGGER = LoggerFactory.getLogger(NativeReentryBenchmark.class);

    /** Whether the loader queries CPU status during the first resource lookup. */
    @Param({"false", "true"})
    public boolean recursive;

    @SuppressWarnings("NotNullFieldNotInitialized")
    private URLClassLoader loader;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Object capabilities;
    @SuppressWarnings("NotNullFieldNotInitialized")
    private Method loaded;
    private int reads;

    /** Creates the benchmark without initializing native backends. */
    public NativeReentryBenchmark() {}

    /**
     * Loads a private copy of the API before timing its first CPU lookup.
     *
     * @throws ReflectiveOperationException if the isolated API cannot be initialized
     */
    @Setup
    public void prepare() throws ReflectiveOperationException {
        var core = SiliconRandom.class.getProtectionDomain().getCodeSource().getLocation();
        loader = new URLClassLoader(new URL[] {core}, ClassLoader.getPlatformClassLoader()) {
            @Override
            public @Nullable InputStream getResourceAsStream(String name) {
                if (name.startsWith("META-INF/com.smushytaco/silicon-random/native/")
                        && ++reads == 1 && recursive) {
                    query();
                }
                return super.getResourceAsStream(name);
            }
        };
        var api = loader.loadClass(SiliconRandom.class.getName());
        capabilities = api.getMethod("capabilities").invoke(null);
        loaded = capabilities.getClass().getMethod("nativeLibraryLoaded");
    }

    private boolean query() {
        try {
            return (boolean) loaded.invoke(capabilities);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    /** {@return the number of helper resource reads required for the first successful load} */
    @Benchmark
    public int load() {
        if (reads != 0 || !query() || reads == 0)
            throw new IllegalStateException("Expected one cold discovery with native access");
        return reads;
    }

    /**
     * Records the resource count outside the timed operation and closes the isolated loader.
     *
     * @throws IOException if the class loader cannot be closed
     */
    @TearDown
    public void close() throws IOException {
        loader.close();
        LOGGER.info("CPU helper reads: {}", reads);
    }
}
