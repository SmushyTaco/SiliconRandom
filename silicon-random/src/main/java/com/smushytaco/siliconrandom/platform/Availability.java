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

package com.smushytaco.siliconrandom.platform;

/** Result of capability discovery or an individual selection attempt. */
public enum Availability {
    /** Backend ready. */
    AVAILABLE,
    /** Incompatible architecture. */
    UNSUPPORTED_ARCHITECTURE,
    /** CPU capability unavailable. */
    UNSUPPORTED_CPU,
    /** Unsupported operating system. */
    UNSUPPORTED_OS,
    /** Native access has not been enabled. */
    NATIVE_ACCESS_DISABLED,
    /** Native library failed to load. */
    NATIVE_LIBRARY_MISSING,
    /** The CPU helper failed archive decoding, size verification or SHA-256 verification. */
    NATIVE_INTEGRITY_FAILED,
    /** Discovery, reader initialization or a probe failed. */
    PROBE_FAILED,
    /** No result yet, including a recursive query during initial CPU discovery. */
    UNKNOWN,
    /** An I/O failure prevented reading or staging the CPU helper. */
    NATIVE_IO_FAILED
}
