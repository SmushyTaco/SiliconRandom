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

package com.smushytaco.siliconrandom.report;

import com.smushytaco.siliconrandom.Source;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Operational sample. This does not assess the quality of entropy.
 *
 * @param source selected mechanism
 * @param status probe result
 * @param timestamp when the probe finished
 * @param successfulReads completed words
 * @param failedReads unsuccessful attempts
 * @param elapsed time spent probing
 * @param diagnostic failure description
 */
public record HealthReport(
        Source source,
        HealthStatus status,
        Instant timestamp,
        long successfulReads,
        long failedReads,
        Duration elapsed,
        Optional<String> diagnostic) {}
