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

// CI only. A fresh process handles each query. Only status codes cross the boundary.
#if defined(__x86_64__)
#include <cpuid.h>
#elif defined(__APPLE__)
#include <errno.h>
#include <sys/types.h>
#include <sys/sysctl.h>
#elif defined(__linux__) || defined(__FreeBSD__)
#include <sys/auxv.h>
#ifdef __linux__
#include <asm/hwcap.h>
#include <errno.h>
#endif
#endif

// Keep these exit codes in sync with InstructionDiagnostic.
enum { EXECUTED = 40, UNSUPPORTED = 41, UNKNOWN = 42, NO_FLAG = 43, ABSENT = 44,
       FLAGS = 64, RANDOM = 1, SEED = 2 };

static int advertised(void) {
#if defined(__x86_64__)
    unsigned int a, b, c, d;
    int flags = FLAGS;
    if (__get_cpuid(1, &a, &b, &c, &d) && (c & bit_RDRND)) flags |= RANDOM;
    if (__get_cpuid_count(7, 0, &a, &b, &c, &d) && (b & bit_RDSEED)) flags |= SEED;
    return flags;
#elif defined(_WIN32)
    return NO_FLAG; // Windows has no documented processor flag for FEAT_RNG.
#elif defined(__APPLE__)
    int flag = 0;
    size_t size = sizeof(flag);
    if (sysctlbyname("hw.optional.arm.FEAT_RNG", &flag, &size, NULL, 0) != 0)
        return errno == ENOENT ? ABSENT : UNKNOWN;
    if (size != sizeof(flag)) return UNKNOWN;
    return flag ? FLAGS | RANDOM | SEED : FLAGS;
#else
#ifdef __linux__
    errno = 0;
    unsigned long flags = getauxval(AT_HWCAP2);
    if (!flags && errno) return UNKNOWN;
#else
    unsigned long flags = 0;
    if (elf_aux_info(AT_HWCAP2, &flags, sizeof(flags)) != 0) return UNKNOWN;
#endif
    return flags & HWCAP2_RNG ? FLAGS | RANDOM | SEED : FLAGS;
#endif
}

static int query(char mode) {
    if (mode == 'F') return advertised();
    if (mode != 'R' && mode != 'S') return UNKNOWN;

    // A temporary lack of entropy still proves that the instruction executed.
    unsigned long long ignored;
#if defined(__x86_64__)
    if (mode == 'R') __asm__ volatile ("rdrand %0" : "=r"(ignored) :: "cc");
    else __asm__ volatile ("rdseed %0" : "=r"(ignored) :: "cc");
#elif defined(__aarch64__)
    if (mode == 'R') __asm__ volatile ("mrs %0, S3_3_C2_C4_0" : "=r"(ignored) :: "cc");
    else __asm__ volatile ("mrs %0, S3_3_C2_C4_1" : "=r"(ignored) :: "cc");
#else
#error Unsupported processor
#endif
    return EXECUTED;
}

#ifdef _WIN32
// The parent recognizes STATUS_ILLEGAL_INSTRUCTION if the instruction traps.
__declspec(dllimport) unsigned GetEnvironmentVariableA(const char *, char *, unsigned);
__declspec(dllimport) unsigned SetErrorMode(unsigned);
__declspec(dllimport) __declspec(noreturn) void ExitProcess(unsigned);

void probe(void) {
    SetErrorMode(0x0001 | 0x0002);
    char mode[2];
    ExitProcess(GetEnvironmentVariableA("SR_DIAGNOSTIC", mode, 2) == 1 ? query(mode[0]) : UNKNOWN);
}
#else
#include <signal.h>
#include <stdlib.h>
#include <unistd.h>

static void illegal_instruction(int signal_number) {
    (void)signal_number;
    _exit(UNSUPPORTED);
}

int main(void) {
    const char *mode = getenv("SR_DIAGNOSTIC");
    if (!mode || signal(SIGILL, illegal_instruction) == SIG_ERR) return UNKNOWN;
    alarm(5);
    return query(mode[0]);
}
#endif
