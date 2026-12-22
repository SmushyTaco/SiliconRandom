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

package com.smushytaco.siliconrandom.examples;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.report.SelectionReport;
import org.jspecify.annotations.NullMarked;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Demonstrates explicit selection and source diagnostics. */
@NullMarked
final class Inspect {
    private static final Logger LOGGER = LoggerFactory.getLogger(Inspect.class);

    private Inspect() {}

    /** Runs one bounded draw. */
    static void main() {
        var generator = SiliconRandom.builder()
                .sources(Source.RDSEED, Source.RNDRRS, Source.OS, Source.JDK)
                .statistics(true)
                .build();
        SelectionReport selection = generator.selectionReport();
        LOGGER.info("Selection = {}", selection);
        LOGGER.info("Die roll = {}", generator.nextInt(1, 7));
        LOGGER.info("Statistics = {}", generator.statistics());
    }
}
