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

package com.smushytaco.siliconrandom.internal;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.SourceUnavailableException;
import org.jspecify.annotations.Nullable;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;

/**
 * One independently seeded DRBG per generator. Bound temporary storage for slices and native
 * buffers.
 */
final class JdkReader implements Reader {
    private static final int BLOCK = 8192;
    // Two exact lengths cover a block and its tail. A word must not evict either.
    // Platform threads retain only JDK arrays, at most two blocks plus one word.
    private static final int WORD_SLOT = 2;
    @SuppressWarnings("java:S5164")
    private static final ThreadLocal<byte[] @Nullable []> TEMP =
            ThreadLocal.withInitial(() -> new byte[WORD_SLOT + 1][]);
    private final SecureRandom random;

    JdkReader(SecureRandom random) {
        this.random = random;
    }

    static JdkReader open() {
        try {
            return new JdkReader(SecureRandom.getInstance("DRBG", "SUN"));
        } catch (GeneralSecurityException e) {
            var error = new SourceUnavailableException(Source.JDK, "SUN DRBG unavailable");
            error.initCause(e);
            throw error;
        }
    }

    /** Fills a validated heap range without allocating a segment view of the array. */
    void readArray(byte[] array, int from, int size) {
        if (from == 0 && size == array.length) random.nextBytes(array);
        else copyRange(null, array, from, size);
    }

    @Override
    public int read(MemorySegment out, int size) {
        if (!out.isNative()
                && out.heapBase().orElse(null) instanceof byte[] array
                && array.length == size
                && out.address() == 0
                && out.byteSize() == size) {
            random.nextBytes(array);
            return size;
        }
        copyRange(out, null, 0, size);
        return size;
    }

    /** Exactly one destination is present. Its validated range bounds all the offsets below. */
    private void copyRange(
            @Nullable MemorySegment out, byte @Nullable [] array, int from, int size) {
        int prefix = size - size % BLOCK;
        if (prefix > 0) copyBlocks(out, array, from, from + prefix, BLOCK);
        if (prefix < size) copyBlocks(out, array, from + prefix, from + size, size - prefix);
    }

    /** Requests exactly the bytes to copy and wipes even a partially filled block on failure. */
    private void copyBlocks(
            @Nullable MemorySegment out, byte @Nullable [] array, int offset, int end, int length) {
        var slots = Thread.currentThread().isVirtual() ? null : TEMP.get();
        byte[] bytes = null;
        // Remove borrowed arrays until they have been wiped, including on reentry.
        if (slots != null && length == Long.BYTES) {
            bytes = slots[WORD_SLOT];
            slots[WORD_SLOT] = null;
        } else if (slots != null) {
            for (int i = 0; i < WORD_SLOT; i++) {
                if (slots[i] != null && slots[i].length == length) {
                    bytes = slots[i];
                    slots[i] = null;
                    break;
                }
            }
        }
        if (bytes == null) bytes = new byte[length];
        try {
            for (; offset < end; offset += length) {
                random.nextBytes(bytes);
                if (array != null) System.arraycopy(bytes, 0, array, offset, length);
                else MemorySegment.copy(bytes, 0, Objects.requireNonNull(out), ValueLayout.JAVA_BYTE, offset, length);
            }
        } finally {
            Arrays.fill(bytes, (byte) 0);
            if (slots != null && length == Long.BYTES) {
                slots[WORD_SLOT] = bytes;
            } else if (slots != null) {
                if (slots[0] != null) slots[1] = slots[0];
                slots[0] = bytes;
            }
        }
    }
}
