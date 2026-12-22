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

package com.smushytaco.siliconrandom;

import jdk.jfr.consumer.RecordingFile;
import org.jspecify.annotations.NullMarked;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** Checks the recording produced by the native executable using the host JDK's JFR reader. */
@NullMarked
public final class NativeImageRecording {
    private static final String PREFIX = "com.smushytaco.siliconrandom.";

    private NativeImageRecording() {}

    /**
     * Requires all five event types, including both directions of the scripted transition.
     *
     * @param args path of the completed recording
     * @throws IOException if the recording cannot be read
     */
    @SuppressWarnings({"java:S1192", "java:S6916"})
    static void main(String[] args) throws IOException {
        var missing = new HashSet<>(Set.of("Selection", "Generation", "Fallback", "Recovery",
                "RetryStall", "Failure"));
        for (var event : RecordingFile.readAllEvents(Path.of(args[0]))) {
            String name = event.getEventType().getName();
            if (!name.startsWith(PREFIX)) continue;
            if (event.hasField("message") || event.hasField("output") || event.hasField("sample"))
                throw new AssertionError("Unexpected payload field in " + name);
            switch (name.substring(PREFIX.length())) {
                case "Selection" -> {
                    if (event.getBoolean("startupFallback") && "OS".equals(event.getString("source")))
                        missing.remove("Selection");
                }
                case "Generation" -> {
                    if (event.getBoolean("success") && event.getLong("requested") == 16
                            && "RDSEED".equals(event.getString("preferred")))
                        missing.remove("Generation");
                }
                case "Transition" -> {
                    boolean recovery = event.getBoolean("recovery");
                    if ((recovery ? "RDRAND" : "RDSEED").equals(event.getString("from"))
                            && (recovery ? "RDSEED" : "RDRAND").equals(event.getString("to")))
                        missing.remove(recovery ? "Recovery" : "Fallback");
                }
                case "RetryStall" -> {
                    if (event.getInt("retries") == 16 && "RDSEED".equals(event.getString("source")))
                        missing.remove("RetryStall");
                }
                case "Failure" -> {
                    if ("RDSEED".equals(event.getString("source"))
                            && (PREFIX + "exception.RetryLimitExceededException").equals(event.getString("exceptionType")))
                        missing.remove("Failure");
                }
                default -> throw new AssertionError("Unexpected SiliconRandom event " + name);
            }
        }
        if (!missing.isEmpty()) throw new AssertionError("Missing or incorrect JFR events: " + missing);
    }
}
