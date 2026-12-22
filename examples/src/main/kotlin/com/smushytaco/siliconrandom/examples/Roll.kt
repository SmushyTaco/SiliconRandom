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

package com.smushytaco.siliconrandom.examples

import com.smushytaco.siliconrandom.kotlin.nextInt
import com.smushytaco.siliconrandom.kotlin.siliconRandom
import com.smushytaco.siliconrandom.kotlin.source
import com.smushytaco.siliconrandom.kotlin.statistics
import com.smushytaco.siliconrandom.report.RandomStatistics
import org.slf4j.LoggerFactory

private val logger = LoggerFactory.getLogger("com.smushytaco.siliconrandom.examples.Roll")

/** Roll a die with the bulk generation policy. */
fun main() {
    val rng = siliconRandom {
        fast()
        statistics = true
    }
    logger.info("Roll from {} = {}", rng.source, rng.nextInt(1..6))
    val snapshot: RandomStatistics = rng.statistics
    logger.info("Statistics = {}", snapshot)
}
