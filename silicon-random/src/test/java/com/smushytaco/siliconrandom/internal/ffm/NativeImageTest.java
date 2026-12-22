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

import com.smushytaco.siliconrandom.platform.FailureReason;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class NativeImageTest {
    @Test
    void everyTargetMatchesItsCompiledMetadataAndPublishedChecksum() throws Exception {
        assertEquals(
                Set.of(
                        "windows-x86_64", "windows-aarch64", "windows-aarch64-probe",
                        "macos-x86_64", "macos-aarch64",
                        "linux-x86_64", "linux-aarch64", "freebsd-x86_64", "freebsd-aarch64"),
                NativeDigests.IMAGES.keySet());
        for (var entry : NativeDigests.IMAGES.entrySet()) {
            var image = entry.getValue();
            assertTrue(image.path().startsWith(entry.getKey() + "/"));
            assertTrue(image.size() > 0 && image.size() <= 1_048_576);
            assertEquals(image.size(), image.load().length);
            var checksum = NativeImage.ROOT + image.path() + ".sha256";
            try (var stream = getClass().getResourceAsStream(checksum)) {
                assertNotNull(stream);
                assertEquals(image.sha256(), new String(stream.readNBytes(65), StandardCharsets.US_ASCII));
            }
        }
    }

    @Test
    void rejectsMissingTruncatedAndModifiedImages() throws Exception {
        var image = NativeDigests.IMAGES.get("windows-x86_64");
        var missing = new NativeImage("absent", image.size(), image.sha256());
        assertThrows(FileNotFoundException.class, missing::load);
        var original = image.load();
        for (int length : List.of(0, original.length - 1)) {
            var truncated = new ByteArrayInputStream(original, 0, length);
            var shortRead = assertThrows(NativeImage.IntegrityFailure.class, () -> image.verify(truncated));
            assertEquals(FailureReason.NATIVE_SIZE_MISMATCH, NativeAccess.failureReason(shortRead));
        }
        original[original.length - 1] ^= 1;
        var modified = new ByteArrayInputStream(original);
        var failure = assertThrows(NativeImage.IntegrityFailure.class, () -> image.verify(modified));
        assertEquals(FailureReason.NATIVE_DIGEST_MISMATCH, NativeAccess.failureReason(failure));
        assertTrue(failure.getMessage().contains("SHA-256"));
    }

    @Test
    void verifiesShortReadsDirectlyInTheReturnedArray() throws Exception {
        var image = NativeDigests.IMAGES.get("macos-aarch64");
        var bytes = image.load();
        var stream =
                new InputStream() {
                    private final InputStream source = new ByteArrayInputStream(bytes);
                    byte[] destination;

                    @Override
                    public int read(byte @NonNull [] target, int offset, int length) throws IOException {
                        if (destination != null) assertSame(destination, target);
                        destination = target;
                        return source.read(target, offset, Math.min(length, 127));
                    }

                    @Override
                    public int read() throws IOException {
                        return source.read();
                    }
                };
        var actual = image.verify(stream);
        assertSame(stream.destination, actual);
        assertArrayEquals(bytes, actual);
    }

    @Test
    void rejectsTrailingBytesWithoutReadingTheRestOfTheStream() throws Exception {
        var image = NativeDigests.IMAGES.get("linux-aarch64");
        var oversized = new ByteArrayInputStream(Arrays.copyOf(image.load(), image.size() + 1000));
        var failure = assertThrows(NativeImage.IntegrityFailure.class, () -> image.verify(oversized));
        assertEquals(FailureReason.NATIVE_SIZE_MISMATCH, NativeAccess.failureReason(failure));
        assertEquals(999, oversized.available());
    }
}
