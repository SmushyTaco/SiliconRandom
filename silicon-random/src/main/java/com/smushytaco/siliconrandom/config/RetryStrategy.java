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

package com.smushytaco.siliconrandom.config;

/** Wait strategy after a temporarily unsuccessful read. */
public enum RetryStrategy {
    /** Retry immediately. */
    IMMEDIATE,
    /** Issue a spin hint. */
    SPIN_WAIT,
    /** Yield the thread. */
    YIELD,
    /** Pause with a bounded exponential delay. */
    BACKOFF,
    /** Spin then yield then back off. */
    ADAPTIVE
}
