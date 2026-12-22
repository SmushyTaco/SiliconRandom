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

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.NativeRandomException;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.platform.OperatingSystem;

import java.lang.foreign.*;
import java.lang.invoke.VarHandle;

import static java.lang.foreign.ValueLayout.*;

/** Captures errno atomically with the downcall, preserving a completed prefix after a signal. */
final class UnixRandom {
    private static final int EINTR = 4;
    private static final int INTERRUPT_LIMIT = 256;

    private UnixRandom() {}

    @FunctionalInterface
    interface Call {
        // Positive byte count, zero on no progress or negative errno.
        long invoke(MemorySegment output, long length) throws Throwable;
    }

    static Reader link(OperatingSystem os) {
        var linker = Linker.nativeLinker();
        var stateLayout = Linker.Option.captureStateLayout();
        VarHandle errno = stateLayout.varHandle(MemoryLayout.PathElement.groupElement("errno"));
        var getrandom =
                linker.downcallHandle(
                        linker.defaultLookup().findOrThrow("getrandom"),
                        FunctionDescriptor.of(JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_INT),
                        Linker.Option.captureCallState("errno"));
        var state = ThreadLocal.withInitial(() -> Arena.ofAuto().allocate(stateLayout));
        return reader(
                os,
                (out, length) -> {
                    MemorySegment saved = state.get();
                    long n = (long) getrandom.invokeExact(saved, out, length, 0);
                    if (n != -1) return n;
                    return -(long) (int) errno.get(saved, 0L);
                });
    }

    static Reader reader(OperatingSystem os, Call call) {
        return (out, size) -> {
            int offset = 0;
            int interrupts = 0;
            while (offset < size) {
                int needed = size - offset;
                long count = call.invoke(out.asSlice(offset, needed), needed);
                if (count == -EINTR && interrupts++ < INTERRUPT_LIMIT) continue;
                if (count < 0) {
                    int code = (int) -count;
                    throw new NativeRandomException("getrandom", code, reason(os, code));
                }
                if (count == 0 || count > needed)
                    throw new RandomGenerationException(
                            Source.OS, "getrandom returned invalid byte count " + count);
                offset += (int) count;
                interrupts = 0;
            }
            return size;
        };
    }

    private static String reason(OperatingSystem os, int errno) {
        if (errno == (os == OperatingSystem.LINUX ? 11 : 35))
            return "EAGAIN: resource temporarily unavailable";
        if (errno == (os == OperatingSystem.LINUX ? 38 : 78))
            return "ENOSYS: system call unavailable";
        return switch (errno) {
            case 1 -> "EPERM: operation not permitted";
            case EINTR -> "EINTR: too many consecutive interruptions";
            case 5 -> "EIO: input/output error";
            case 14 -> "EFAULT: invalid address";
            case 22 -> "EINVAL: invalid argument";
            default -> os + " system error";
        };
    }
}
