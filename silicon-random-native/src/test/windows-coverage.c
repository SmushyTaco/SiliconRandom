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

#include <assert.h>
#include "../windows-coverage.h"

// Simulate groups of two and one processors, including a topology change mid-probe.
static int masks[3];
static unsigned int calls, last_total;

static unsigned int count(unsigned short group) {
    if (group == 0xffff) return calls ? last_total : 3;
    return group == 0 ? 2 : 1;
}

static int sample(unsigned short group, unsigned int index) {
    assert(group < 2 && index < count(group));
    assert(calls == group * 2u + index);
    return masks[calls++];
}

static int check(int first, int second, int third, unsigned int maximum, unsigned int final) {
    masks[0] = first;
    masks[1] = second;
    masks[2] = third;
    calls = 0;
    last_total = final;
    return common_features(2, maximum, count, sample);
}

int main(void) {
    assert(check(12, 12, 12, 3, 3) == 12);
    assert(calls == 3);
    assert(check(12, 4, 12, 3, 3) == 4);
    assert(check(12, 12, 8, 3, 3) == 8);
    assert(check(12, 4, 8, 3, 3) == 0);
    assert(check(12, 0, 12, 3, 3) == 0);
    assert(calls == 3);
    assert(check(0, 12, AFFINITY_FAILED, 3, 3) == AFFINITY_FAILED);
    assert(check(12, AFFINITY_FAILED, 12, 3, 3) == AFFINITY_FAILED);
    assert(check(12, 12, 12, 3, 4) == INCOMPLETE_COVERAGE);
    assert(check(0, 0, 0, 3, 4) == INCOMPLETE_COVERAGE);
    assert(check(12, 12, 12, 4, 3) == INCOMPLETE_COVERAGE);
    assert(calls == 0);
    assert(common_features(1, 3, count, sample) == INCOMPLETE_COVERAGE);
    assert(common_features(0, 3, count, sample) == INCOMPLETE_COVERAGE);
    return 0;
}
