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

/** Direct CPU and operating system randomness with explicit source selection. */
@org.jspecify.annotations.NullMarked
module com.smushytaco.siliconrandom {
    requires static transitive org.jspecify;
    requires static jdk.jfr;

    exports com.smushytaco.siliconrandom;
    exports com.smushytaco.siliconrandom.config;
    exports com.smushytaco.siliconrandom.exception;
    exports com.smushytaco.siliconrandom.platform;
    exports com.smushytaco.siliconrandom.report;
    exports com.smushytaco.siliconrandom.listener;
}
