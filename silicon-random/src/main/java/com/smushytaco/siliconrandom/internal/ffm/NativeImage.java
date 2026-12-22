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

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.Serial;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Build-time expectations for one CPU helper.
 *
 * @param path relative path within the native resource directory
 * @param size exact byte count, bounded at build time
 * @param sha256 expected SHA-256 in hexadecimal
 */
record NativeImage(String path, int size, String sha256) {
    /** Namespace shared by the bundled libraries and the Windows ARM64 probe. */
    static final String ROOT = "/META-INF/com.smushytaco/silicon-random/native/";

    /** Signals a CPU helper whose length or digest could not be verified. */
    static final class IntegrityFailure extends IOException {
        @Serial private static final long serialVersionUID = 1L;

        final FailureReason reason;

        IntegrityFailure(FailureReason reason, String message) {
            super(message);
            this.reason = reason;
        }
    }

    /** Reads the selected resource using only the compiled expectations. */
    byte[] load() throws IOException {
        try (var stream = NativeImage.class.getResourceAsStream(ROOT + path)) {
            if (stream == null) throw new FileNotFoundException("Missing CPU helper: " + path);
            return verify(stream);
        }
    }

    /** Reads at most the expected length plus one byte and rejects trailing data. */
    byte[] verify(InputStream stream) throws IOException {
        byte[] bytes = new byte[size];
        if (stream.readNBytes(bytes, 0, size) != size || stream.read() != -1)
            throw new IntegrityFailure(FailureReason.NATIVE_SIZE_MISMATCH,
                    "CPU helper size mismatch: " + path);
        try {
            byte[] actual = MessageDigest.getInstance("SHA-256").digest(bytes);
            if (!MessageDigest.isEqual(HexFormat.of().parseHex(sha256), actual))
                throw new IntegrityFailure(FailureReason.NATIVE_DIGEST_MISMATCH,
                    "CPU helper SHA-256 mismatch: " + path);
        } catch (NoSuchAlgorithmException unavailable) {
            var failure = new IntegrityFailure(FailureReason.NATIVE_DIGEST_UNAVAILABLE,
                    "SHA-256 unavailable for CPU helper: " + path);
            failure.initCause(unavailable);
            throw failure;
        }
        return bytes;
    }
}
