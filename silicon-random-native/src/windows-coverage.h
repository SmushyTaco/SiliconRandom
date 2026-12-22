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

// Only enable instructions shared by every logical processor in a stable topology.
// Bits 0 and 1 are reserved for failures, distinct from a verified empty mask.
enum { INCOMPLETE_COVERAGE = 1, AFFINITY_FAILED = 2 };
static int common_features(unsigned short groups, unsigned int maximum,
                           unsigned int (*count)(unsigned short),
                           int (*sample)(unsigned short, unsigned int)) {
    const unsigned short all = 0xffff;
    unsigned int total = count(all);
    if (!total || !groups || total != maximum) return INCOMPLETE_COVERAGE;

    int mask = 4 | 8;
    unsigned int visited = 0;
    for (unsigned short group = 0; group < groups; ++group) {
        unsigned int active = count(group);
        if (!active || active > 64) return INCOMPLETE_COVERAGE;
        for (unsigned int index = 0; index < active; ++index) {
            int result = sample(group, index);
            if (result == AFFINITY_FAILED) return AFFINITY_FAILED;
            // Even an empty intersection needs complete, stable coverage.
            mask &= result;
            ++visited;
        }
    }
    return visited == total && count(all) == total ? mask : INCOMPLETE_COVERAGE;
}
