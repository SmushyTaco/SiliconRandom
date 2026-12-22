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

// SPDX-License-Identifier: Apache-2.0
// No CRT, syscalls, shared RNG state, or CPU-specific instructions before detection.
typedef unsigned long long word;
typedef unsigned char byte;
#ifdef _WIN32
#define API __declspec(dllexport)
#else
#define API __attribute__((visibility("default")))
#endif

#if defined(__x86_64__)
typedef unsigned int u32;
static void cpuid(u32 leaf, u32 *r) {
    __asm__ volatile ("cpuid" : "=a"(r[0]), "=b"(r[1]), "=c"(r[2]), "=d"(r[3])
                      : "a"(leaf), "c"(0));
}

// The caller supplies a zeroed, 4-byte-aligned 64-byte buffer.
API int sr_features(u32 *info) {
    u32 r[4];
    cpuid(0, r);
    u32 highest = r[0];
    info[0] = r[1]; info[1] = r[3]; info[2] = r[2];
    int mask = 0;
    if (highest >= 1) {
        cpuid(1, r);
        if (r[2] & (1u << 30)) mask |= 2;
    }
    if (highest >= 7) {
        cpuid(7, r);
        if (r[1] & (1u << 18)) mask |= 1;
    }
    cpuid(0x80000000u, r);
    if (r[0] >= 0x80000004u)
        for (u32 i = 0; i < 3; ++i) cpuid(0x80000002u + i, info + 4 + i * 4);
    return mask;
}

static int draw(int source, word *out) {
    byte ok;
    if (source == 1)
        __asm__ volatile ("rdseed %0; setc %1" : "=&r"(*out), "=qm"(ok) :: "cc");
    else if (source == 2)
        __asm__ volatile ("rdrand %0; setc %1" : "=&r"(*out), "=qm"(ok) :: "cc");
    else return 0;
    return ok;
}
#elif defined(__aarch64__)
#include "arm.h"
API int sr_features(void *info) {
    (void)info;
    // Java checks OS flags or runs the isolated Windows probe before enabling reads.
    return 0;
}
#else
#error unsupported processor
#endif

// Stop at the first unavailable word. The caller owns the bounded retry
// policy. Never use the numerical value of a word as a success flag.
API int sr_fill(int source, byte *destination, int length) {
    int offset = 0;
    while (offset < length) {
        word value;
        if (!draw(source, &value)) break;
        int count = length - offset < 8 ? length - offset : 8;
        for (int i = 0; i < count; ++i) {
            destination[offset++] = (byte)value;
            value >>= 8;
        }
    }
    return offset;
}
