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

package com.smushytaco.siliconrandom.platform;

/** Operation in progress when a failure occurred. */
public enum FailureStage {
    /** Detecting a platform capability or loading a backend. */
    DISCOVERY,
    /** Opening a reader for a discovered backend. */
    READER_INITIALIZATION,
    /** Checking a reader before accepting it for generation. */
    STARTUP_PROBE,
    /** Producing output requested by a caller. */
    GENERATION,
    /** Sampling an existing generator for an operational health report. */
    HEALTH_PROBE,
    /** Aggregating rejections after exhausting the candidate list. */
    SELECTION
}
