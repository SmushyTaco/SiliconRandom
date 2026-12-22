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

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.TestSources;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.RetryLimitExceededException;
import com.smushytaco.siliconrandom.internal.Engine;
import com.smushytaco.siliconrandom.internal.Reader;
import com.smushytaco.siliconrandom.listener.RandomListener;
import jdk.jfr.FlightRecorder;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.jspecify.annotations.NonNull;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class FlightRecordingTest {
    private static final String PREFIX = "com.smushytaco.siliconrandom.";

    @Test
    void eventChecksFollowRecordingChanges(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(FlightRecorder.isAvailable());
        var file = dir.resolve("switch.jfr");
        var event = PREFIX + "Transition";
        try (var recording = new Recording()) {
            recording.disable(event);
            recording.start();
            Events.transition(Source.RDSEED, Source.RDRAND, false);
            recording.enable(event).withoutStackTrace();
            Events.transition(Source.RDRAND, Source.RDSEED, true);
            recording.disable(event);
            Events.transition(Source.RDSEED, Source.RDRAND, false);
            recording.stop();
            recording.dump(file);
        }
        var transitions =
                RecordingFile.readAllEvents(file).stream()
                        .filter(e -> e.getEventType().getName().equals(event))
                        .toList();
        assertEquals(1, transitions.size());
        assertEquals("RDRAND", transitions.getFirst().getString("from"));
        assertEquals("RDSEED", transitions.getFirst().getString("to"));
        assertTrue(transitions.getFirst().getBoolean("recovery"));
    }

    @Test
    void throwingRecoveryStillRecordsBothBackendTransitions(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(FlightRecorder.isAvailable());
        var file = dir.resolve("mixed.jfr");
        var callback = new IllegalStateException("recovery callback");
        var notifications = new AtomicInteger();
        var listener =
                new RandomListener() {
                    @Override
                    public void onRecovery(@NonNull Source from, @NonNull Source to) {
                        throw callback;
                    }

                    @Override
                    public void onFallback(@NonNull Source from, @NonNull Source to) {
                        notifications.incrementAndGet();
                    }
                };
        var calls = new AtomicInteger();
        Reader primary = (_, _) -> calls.getAndIncrement() == 0 ? 0 : 8;
        Reader partner = (_, n) -> n;
        var config = SiliconRandom.builder().startupCheck(StartupCheck.NONE).statistics(true).configuration();
        var rng = TestSources.select(config, listener, s -> s == Source.RDSEED ? primary : partner);
        rng.nextLong();
        try (var recording = new Recording()) {
            recording.enable(PREFIX + "Transition").withoutStackTrace();
            recording.start();
            assertSame(callback, assertThrows(IllegalStateException.class, () -> rng.bytes(16)));
            recording.stop();
            recording.dump(file);
        }
        var events =
                RecordingFile.readAllEvents(file).stream()
                        .filter(e -> e.getEventType().getName().equals(PREFIX + "Transition"))
                        .map(e -> e.getBoolean("recovery"))
                        .toList();
        assertEquals(List.of(true, false), events);
        assertEquals(1, notifications.get());
        assertEquals(2, rng.statistics().fallbackEvents());
        assertEquals(1, rng.statistics().recoveryEvents());
        assertEquals(1, rng.statistics().failedRequests());
        assertEquals(8, rng.statistics().bytesGenerated());
        assertEquals(Source.RDRAND, rng.activeSource());
    }

    @Test
    void eventsContainMetadataOnly(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(FlightRecorder.isAvailable());
        var file = dir.resolve("operations.jfr");
        var names = List.of("Selection", "Transition", "Failure", "Generation", "RetryStall");
        try (var recording = new Recording()) {
            for (String name : names) recording.enable(PREFIX + name).withoutStackTrace();
            recording.start();
            var attempts = new AtomicInteger();
            var cfg = SiliconRandom.builder().startupCheck(StartupCheck.NONE).configuration();
            var rng =
                    TestSources.select(
                            cfg,
                            Engine.QUIET,
                            s ->
                                    (out, n) -> {
                                        if (s == Source.RDSEED && attempts.getAndIncrement() == 0)
                                            return 0;
                                        out.asSlice(0, n).fill((byte) 42);
                                        return n;
                                    });
            rng.generate(new byte[16]);
            var fixed = cfg.toBuilder().sources(Source.RDSEED).maxRetries(16).configuration();
            var failed = TestSources.select(fixed, Engine.QUIET, _ -> (_, _) -> 0);
            assertThrows(RetryLimitExceededException.class, failed::nextLong);
            recording.stop();
            recording.dump(file);
        }
        var events = RecordingFile.readAllEvents(file);
        for (String name : names)
            assertTrue(
                    events.stream().anyMatch(e -> e.getEventType().getName().equals(PREFIX + name)),
                    name);
        var transitions =
                events.stream()
                        .filter(e -> e.getEventType().getName().equals(PREFIX + "Transition"))
                        .toList();
        assertEquals(2, transitions.size());
        assertTrue(transitions.stream().anyMatch(e -> e.getBoolean("recovery")));
        assertTrue(
                events.stream()
                        .anyMatch(e ->
                                e.getEventType().getName().equals(PREFIX + "Generation")
                                        && "RDSEED".equals(e.getString("preferred"))
                                        && e.getBoolean("success")
                                        && e.getLong("requested") == 16));
        assertTrue(
                events.stream()
                        .anyMatch(e ->
                                e.getEventType().getName().equals(PREFIX + "Failure")
                                        && "RDSEED".equals(e.getString("source"))
                                        && RetryLimitExceededException.class.getName()
                                                .equals(e.getString("exceptionType"))));
        for (var event : events) {
            var name = event.getEventType().getName();
            if (name.equals(PREFIX + "Selection") || name.equals(PREFIX + "RetryStall"))
                assertEquals("RDSEED", event.getString("source"));
            if (name.startsWith(PREFIX)) {
                assertFalse(event.hasField("message"));
                assertFalse(event.hasField("output"));
                assertFalse(event.hasField("sample"));
            }
        }
    }
}
