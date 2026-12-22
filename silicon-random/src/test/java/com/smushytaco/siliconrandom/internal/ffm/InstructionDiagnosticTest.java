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

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.platform.Availability;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertTrue;

@NullMarked
class InstructionDiagnosticTest {
    @ParameterizedTest
    @CsvSource({
        // Separate feature bits, including the case where only one instruction works.
        "RDRAND, 65, AVAILABLE,       40, Yes,        OK",
        "RDSEED, 65, UNSUPPORTED_CPU, 41, No,         OK",
        "RNDR,   66, UNSUPPORTED_CPU, 41, No,         OK",
        "RNDRRS, 66, AVAILABLE,       40, Yes,        OK",
        // No Windows ARM flag vs a missing Apple sysctl.
        "RNDR,   43, AVAILABLE,       40, No OS flag, OK",
        "RNDRRS, 43, UNSUPPORTED_CPU, 41, No OS flag, OK",
        "RNDR,   44, UNSUPPORTED_CPU, 41, Absent,     OK",
        "RNDRRS, 44, UNSUPPORTED_CPU, 40, Absent,     Review",
        // A false negative, a false positive, a flag mismatch and unavailable observations.
        "RDSEED, 67, UNSUPPORTED_CPU, 40, Yes,        Review",
        "RDRAND, 67, AVAILABLE,       41, Yes,        Review",
        "RNDR,   64, AVAILABLE,       40, No,         Review",
        "RNDRRS, 42, UNSUPPORTED_CPU, 41, Unknown,    Review",
        "RDRAND, 67, AVAILABLE,        0, Yes,        Review",
        "RDSEED, 64, NATIVE_IO_FAILED, 41, No,        Review",
        "RNDR,   43, DISCOVERY_FAILED, 41, No OS flag, Review"
    })
    void comparesIndependentObservations(Source source, int flags, Availability detected,
            int result, String flag, String decision) {
        String row = InstructionDiagnostic.row(source, flags, detected, result);
        assertTrue(row.startsWith("| " + source + " | " + flag + " | " + detected + " | "), row);
        assertTrue(row.endsWith("| " + decision + " |\n"), row);
    }
}
