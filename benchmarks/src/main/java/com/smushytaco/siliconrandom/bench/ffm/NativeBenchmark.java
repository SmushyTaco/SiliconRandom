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

import com.smushytaco.siliconrandom.Capabilities;
import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.report.GenerationReport;
import org.openjdk.jmh.annotations.*;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Measures SiliconRandom-specific operations separately from baseline comparisons. */
@State(Scope.Thread)
@OutputTimeUnit(TimeUnit.SECONDS)
@BenchmarkMode(Mode.Throughput)
public class NativeBenchmark {
    /** Constructs a worker state. */
    public NativeBenchmark() {}

    /** Source for buffer reads and construction. */
    @Param({"AUTO", "FAST", "OS", "JDK"})
    public String backend = "AUTO";

    private SiliconRandom rng = SiliconRandom.jdk();
    /** Reused buffers at and beyond the native staging threshold. */
    @State(Scope.Thread)
    public static class Output {
        /** Constructs a worker's output state. */
        public Output() {}

        /** Bytes per fill. */
        @Param({"32", "4096", "8192", "8193", "65536"})
        public int size;

        @SuppressWarnings("NotNullFieldNotInitialized")
        private byte[] heap;
        @SuppressWarnings("NotNullFieldNotInitialized")
        private byte[] padded;
        @SuppressWarnings("NotNullFieldNotInitialized")
        private ByteBuffer heapBuffer;
        @SuppressWarnings("NotNullFieldNotInitialized")
        private MemorySegment heapView;
        @SuppressWarnings("NotNullFieldNotInitialized")
        private ByteBuffer direct;

        /** Allocates all destinations outside the measurement loop. */
        @Setup
        public void allocate() {
            heap = new byte[size];
            padded = new byte[size + 16];
            // Match heapRange's offset of 13 using both a slice offset and a position.
            heapBuffer = ByteBuffer.wrap(padded).position(5).slice().limit(size + 8);
            heapView = MemorySegment.ofArray(heap);
            direct = ByteBuffer.allocateDirect(size);
        }
    }

    /** Reusable destination for a cycle of 32 different slice lengths. */
    @State(Scope.Thread)
    public static class VariableOutput {
        private final byte[] heap = new byte[2048];
        private int iteration;

        /** Allocates a worker's destination outside the measurement loop. */
        public VariableOutput() {}
    }

    /**
     * Fills a heap slice ranging from 32 to 2,016 bytes in steps of 64.
     *
     * @param output worker-local destination and position in the cycle
     * @return the array containing the filled slice
     */
    @Benchmark
    public byte[] variedHeap(VariableOutput output) {
        rng.nextBytes(output.heap, 1, 32 + (output.iteration++ & 31) * 64);
        return output.heap;
    }

    /** Configures each worker independently. */
    @Setup
    public void setup() {
        rng = construct();
    }

    /** {@return a newly selected generator including its startup probe} */
    @Benchmark
    public SiliconRandom construct() {
        return switch (backend) {
            case "AUTO" -> SiliconRandom.auto();
            case "FAST" -> SiliconRandom.fast();
            default -> SiliconRandom.require(Source.valueOf(backend));
        };
    }

    /** {@return the cached system capabilities} */
    @Benchmark
    public Capabilities capabilities() {
        return SiliconRandom.capabilities();
    }

    /**
     * Fills a direct buffer.
     *
     * @param output per-worker destinations
     * @return the filled direct buffer
     */
    @Benchmark
    public ByteBuffer direct(Output output) {
        rng.nextBytes(output.direct.clear());
        return output.direct.flip();
    }

    /**
     * Fills a heap array.
     *
     * @param output per-worker destinations
     * @return the filled array
     */
    @Benchmark
    public byte[] heap(Output output) {
        rng.nextBytes(output.heap);
        return output.heap;
    }

    /**
     * Writes the same number of bytes as {@link #heap(Output)} starting at an unaligned offset.
     *
     * @param output worker-local destination with padding at both ends
     * @return the array containing the filled range
     */
    @Benchmark
    public byte[] heapRange(Output output) {
        rng.nextBytes(output.padded, 13, output.size);
        return output.padded;
    }

    /**
     * Measures the same array range as {@link #heapRange(Output)} with per-request reporting.
     *
     * @param output worker-local padded array
     * @return measurements for the requested bytes
     */
    @Benchmark
    public GenerationReport heapRangeReport(Output output) {
        return rng.generate(output.padded, 13, output.size);
    }

    /**
     * Fills the same range as {@link #heapRange(Output)} through a reused heap buffer slice.
     *
     * @param output worker-local slice with a nonzero array offset and position
     * @return the buffer advanced to its limit
     */
    @Benchmark
    public ByteBuffer heapBuffer(Output output) {
        rng.nextBytes(output.heapBuffer.position(8));
        return output.heapBuffer;
    }

    /**
     * Measures a heap buffer slice fill including per-request reporting.
     *
     * @param output worker-local slice used by {@link #heapBuffer(Output)}
     * @return measurements for the filled range
     */
    @Benchmark
    public GenerationReport heapBufferReport(Output output) {
        return rng.generate(output.heapBuffer.position(8));
    }

    /**
     * Fills the same array through a heap segment created before measurement.
     *
     * @param output per-worker destination and its prebuilt view
     * @return the filled array
     */
    @Benchmark
    public byte[] heapView(Output output) {
        rng.nextBytes(output.heapView);
        return output.heap;
    }

    /**
     * Measures one draw per short-lived virtual thread, including task scheduling.
     *
     * @return the generated word
     * @throws Exception if the task fails or the worker is interrupted
     */
    @Benchmark
    public long virtualWord() throws Exception {
        var task = new FutureTask<>(rng::nextLong);
        Thread.startVirtualThread(task);
        return task.get();
    }
}
