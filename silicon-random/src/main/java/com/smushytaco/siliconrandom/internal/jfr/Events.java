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

package com.smushytaco.siliconrandom.internal.jfr;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.RandomGenerationException;
import org.jspecify.annotations.Nullable;

/** Optional JFR boundary. A runtime image without jdk.jfr never loads the event classes. */
public final class Events {
    private static final boolean PRESENT = ModuleLayer.boot().findModule("jdk.jfr").isPresent();

    private Events() {}

    /** Tracks an enabled generation event. */
    public interface Timer {
        /**
         * Records the final request status.
         *
         * @param success whether the request completed
         */
        void finish(boolean success);
    }

    private static boolean recording() {
        return PRESENT && JfrEvents.initialized();
    }

    /**
     * Starts a timer only while generation events are enabled.
     *
     * @param source affected randomness source
     * @param bytes requested byte count
     * @return the active timer or null if disabled
     */
    public static @Nullable Timer begin(Source source, long bytes) {
        return recording() ? JfrEvents.begin(source, bytes) : null;
    }

    /**
     * Records the chosen source.
     *
     * @param source affected randomness source
     * @param fallback whether selection skipped an earlier candidate
     */
    public static void selection(Source source, boolean fallback) {
        if (recording()) JfrEvents.selection(source, fallback);
    }

    /**
     * Records fallback or recovery.
     *
     * @param from previous active source
     * @param to new active source
     * @param recovery whether the primary source resumed
     */
    public static void transition(Source from, Source to, boolean recovery) {
        if (recording()) JfrEvents.transition(from, to, recovery);
    }

    /**
     * Reports a failure without logging its message.
     *
     * @param error generation failure
     */
    public static void failure(RandomGenerationException error) {
        if (recording()) JfrEvents.failure(error);
    }

    /**
     * Emits at most one event per uninterrupted stall.
     *
     * @param source affected randomness source
     * @param count current consecutive retry number
     */
    public static void retry(Source source, int count) {
        if (count == 16 && recording()) JfrEvents.retry(source, count);
    }
}
