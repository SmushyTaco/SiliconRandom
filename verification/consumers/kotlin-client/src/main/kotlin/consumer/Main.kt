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

package consumer

import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.config.StartupCheck
import com.smushytaco.siliconrandom.kotlin.nextInt
import com.smushytaco.siliconrandom.kotlin.siliconRandom

/** Exercises the staged Kotlin DSL and its dependency on the Java core. */
fun main() {
    val rng = siliconRandom {
        sources(Source.JDK)
        startupCheck = StartupCheck.EXTENDED
    }
    check(rng.nextInt(1..6) in 1..6)
    check(rng.generate(ByteArray(17)).bytesFrom(Source.JDK) == 17L)
}
