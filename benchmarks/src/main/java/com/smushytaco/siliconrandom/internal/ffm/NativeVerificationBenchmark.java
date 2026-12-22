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

package com.smushytaco.siliconrandom.internal.ffm;

import org.openjdk.jmh.annotations.*;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/** Measures a single helper resource read and verification without loading native code. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@BenchmarkMode(Mode.AverageTime)
public class NativeVerificationBenchmark {
    /** Creates a worker that can check any target regardless of the host. */
    public NativeVerificationBenchmark() {}

    /** Representative CPU images spanning the supported binary formats and sizes. */
    @Param({"windows-x86_64", "linux-aarch64", "macos-aarch64", "freebsd-x86_64"})
    public String target = "windows-x86_64";

    /**
     * Reads and verifies a packaged image. No file is extracted.
     *
     * @return the verified bytes
     * @throws IOException if the image is missing or fails verification
     */
    @Benchmark
    public byte[] verify() throws IOException {
        return NativeDigests.IMAGES.get(target).load();
    }
}
