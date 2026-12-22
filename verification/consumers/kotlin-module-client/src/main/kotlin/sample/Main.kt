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

package sample

import com.smushytaco.siliconrandom.SiliconRandom
import com.smushytaco.siliconrandom.Source
import com.smushytaco.siliconrandom.kotlin.asKotlinRandom
import com.smushytaco.siliconrandom.kotlin.nextInt
import com.smushytaco.siliconrandom.kotlin.siliconRandom
import kotlin.random.Random

/** Named application that consumes the DSL without declaring direct dependencies on its types. */
object KotlinConsumer {
    /** Exercises the adapter, range extension and transitive access to the core and standard library. */
    @JvmStatic
    fun main(args: Array<String>) {
        val generator = siliconRandom { sources(Source.JDK) }
        val adapter = generator.asKotlinRandom()
        val consumer = KotlinConsumer::class.java.module
        check(consumer.name == "sample.kotlin")
        check(adapter.javaClass.module.name == "com.smushytaco.siliconrandom.kotlin")
        check(consumer.canRead(SiliconRandom::class.java.module))
        check(consumer.canRead(Random::class.java.module))
        check(generator.nextInt(1..6) in 1..6)
        check(adapter.nextBytes(32).size == 32)
    }
}
