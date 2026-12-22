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
import jdk.jfr.*;
import org.jspecify.annotations.Nullable;

/** Metadata only. Never store byte buffers, sample values, or exception messages in events. */
final class JfrEvents {
    private JfrEvents() {}

    static boolean initialized() {
        return FlightRecorder.isInitialized();
    }

    @Category("SiliconRandom")
    @StackTrace(false)
    @Enabled(false)
    @Name("com.smushytaco.siliconrandom.Selection")
    @Label("Source selection")
    static final class Selection extends Event {
        static final EventType TYPE = EventType.getEventType(Selection.class);
        final String source;
        final boolean startupFallback;

        Selection(Source source, boolean startupFallback) {
            this.source = source.name();
            this.startupFallback = startupFallback;
        }
    }

    @Category("SiliconRandom")
    @StackTrace(false)
    @Enabled(false)
    @Name("com.smushytaco.siliconrandom.Transition")
    @Label("CPU fallback or recovery")
    static final class Transition extends Event {
        static final EventType TYPE = EventType.getEventType(Transition.class);
        final String from;
        final String to;
        final boolean recovery;

        Transition(Source from, Source to, boolean recovery) {
            this.from = from.name();
            this.to = to.name();
            this.recovery = recovery;
        }
    }

    @Category("SiliconRandom")
    @StackTrace(false)
    @Enabled(false)
    @Name("com.smushytaco.siliconrandom.Failure")
    @Label("Generation failure")
    static final class Failure extends Event {
        static final EventType TYPE = EventType.getEventType(Failure.class);
        final String source;
        final String exceptionType;

        Failure(RandomGenerationException error) {
            source = error.source().name();
            exceptionType = error.getClass().getName();
        }
    }

    @Category("SiliconRandom")
    @StackTrace(false)
    @Enabled(false)
    @Name("com.smushytaco.siliconrandom.RetryStall")
    @Label("Sustained hardware stall")
    static final class RetryStall extends Event {
        static final EventType TYPE = EventType.getEventType(RetryStall.class);
        final String source;
        final int retries;

        RetryStall(Source source, int retries) {
            this.source = source.name();
            this.retries = retries;
        }
    }

    @Category("SiliconRandom")
    @StackTrace(false)
    @Enabled(false)
    @Name("com.smushytaco.siliconrandom.Generation")
    @Label("Generation latency")
    static final class Generation extends Event implements Events.Timer {
        static final EventType TYPE = EventType.getEventType(Generation.class);
        final String preferred;

        @DataAmount
        final long requested;

        boolean success;

        Generation(Source preferred, long requested) {
            this.preferred = preferred.name();
            this.requested = requested;
        }

        @Override
        public void finish(boolean completed) {
            end();
            success = completed;
            if (shouldCommit()) commit();
        }
    }

    static Events.@Nullable Timer begin(Source source, long bytes) {
        if (!Generation.TYPE.isEnabled()) return null;
        var event = new Generation(source, bytes);
        event.begin();
        return event;
    }

    static void selection(Source source, boolean fallback) {
        if (!Selection.TYPE.isEnabled()) return;
        new Selection(source, fallback).commit();
    }

    static void transition(Source from, Source to, boolean recovery) {
        if (!Transition.TYPE.isEnabled()) return;
        new Transition(from, to, recovery).commit();
    }

    static void failure(RandomGenerationException error) {
        if (!Failure.TYPE.isEnabled()) return;
        new Failure(error).commit();
    }

    static void retry(Source source, int count) {
        if (!RetryStall.TYPE.isEnabled()) return;
        new RetryStall(source, count).commit();
    }
}
