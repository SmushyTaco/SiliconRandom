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

// Shared by the ARM64 libraries and the isolated Windows feature probe.
static inline int draw(int source, unsigned long long *out) {
    int ok;
    if (source == 4)
        __asm__ volatile ("mrs %0, S3_3_C2_C4_1; cset %w1, ne" : "=&r"(*out), "=r"(ok) :: "cc");
    else if (source == 8)
        __asm__ volatile ("mrs %0, S3_3_C2_C4_0; cset %w1, ne" : "=&r"(*out), "=r"(ok) :: "cc");
    else return 0;
    return ok;
}
