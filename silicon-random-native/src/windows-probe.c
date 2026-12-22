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

// Standalone ARM64 process. Use the Windows ABI without requiring the Windows SDK or CRT.
#include "arm.h"
#include "windows-coverage.h"

typedef unsigned short group_id;
typedef unsigned int dword;
typedef struct {
    unsigned long long mask;
    group_id group;
    unsigned short reserved[3];
} group_affinity;
typedef struct {
    group_id group;
    unsigned char number, reserved;
} processor_number;

#define IMPORT __declspec(dllimport)
IMPORT group_id GetActiveProcessorGroupCount(void);
IMPORT dword GetActiveProcessorCount(group_id);
IMPORT dword GetMaximumProcessorCount(group_id);
IMPORT void *GetCurrentThread(void);
IMPORT int SetThreadGroupAffinity(void *, const group_affinity *, group_affinity *);
IMPORT void GetCurrentProcessorNumberEx(processor_number *);
IMPORT dword SetErrorMode(dword);
IMPORT __declspec(noreturn) void ExitProcess(dword);

// Keep the potentially faulting instruction in a call covered by the SEH scope.
// An executed instruction with no entropy ready still proves instruction support.
__declspec(noinline) static void attempt(int source) {
    unsigned long long ignored;
    (void)draw(source, &ignored);
}

__declspec(noinline) static int supported(int source) {
    __try {
        attempt(source);
        return source;
    } __except (__exception_code() == 0xc000001dU) { // EXCEPTION_ILLEGAL_INSTRUCTION
        return 0;
    }
}

static int sample(group_id group, dword index) {
    group_affinity affinity = {1ULL << index, group, {0}};
    if (!SetThreadGroupAffinity(GetCurrentThread(), &affinity, 0)) return AFFINITY_FAILED;
    processor_number current;
    GetCurrentProcessorNumberEx(&current);
    if (current.group != group || current.number != index) return AFFINITY_FAILED;
    int mask = supported(8);
    return mask | supported(4);
}

// Only an exact tagged result is accepted by WindowsArmProbe. Never return random bytes.
void probe(void) {
    SetErrorMode(0x0001 | 0x0002); // Fail critical errors and suppress crash dialogs.
    int result = common_features(GetActiveProcessorGroupCount(), GetMaximumProcessorCount(0xffff),
                                 GetActiveProcessorCount, sample);
    ExitProcess(0x53520000U | result);
}
