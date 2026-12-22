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
// A failed pin, missing group, or spare hot-add slot leaves no safe cached result.
static int common_features(unsigned short groups, unsigned int maximum,
                           unsigned int (*count)(unsigned short),
                           int (*sample)(unsigned short, unsigned int)) {
    const unsigned short all = 0xffff;
    unsigned int total = count(all);
    if (!total || !groups || total != maximum) return 0;

    int mask = 4 | 8;
    unsigned int visited = 0;
    for (unsigned short group = 0; group < groups; ++group) {
        unsigned int active = count(group);
        if (!active || active > 64) return 0;
        for (unsigned int index = 0; index < active; ++index) {
            mask &= sample(group, index);
            if (!mask) return 0;
            ++visited;
        }
    }
    return visited == total && count(all) == total ? mask : 0;
}
