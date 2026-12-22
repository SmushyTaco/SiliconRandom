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

package com.smushytaco.siliconrandom.internal;

import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.config.StartupCheck;
import com.smushytaco.siliconrandom.exception.*;
import com.smushytaco.siliconrandom.internal.jfr.Events;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.Availability;
import com.smushytaco.siliconrandom.platform.Backend;
import com.smushytaco.siliconrandom.platform.SourceInfo;
import com.smushytaco.siliconrandom.report.SelectionAttempt;
import com.smushytaco.siliconrandom.report.SelectionReport;

import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

/** Chooses a backend and constructs its engine without exposing the reader to callers. */
public final class SourceSelector {
    private SourceSelector() {}

    /**
     * Builds a generator once source selection succeeds.
     *
     * @param <T> generator type
     */
    @FunctionalInterface
    public interface Factory<T> {
        /**
         * Combines the requested configuration, startup report and initialized engine.
         *
         * @param config immutable generator policy
         * @param report successful selection and prior attempts
         * @param engine initialized generation engine
         * @return the new generator
         */
        T create(RandomConfig config, SelectionReport report, Engine engine);
    }

    private static final Map<Source, SelectionReport> FIRST_CHOICES = firstChoices();

    private static Map<Source, SelectionReport> firstChoices() {
        var reports = new EnumMap<Source, SelectionReport>(Source.class);
        for (Source source : Source.values()) {
            var success = new SelectionAttempt(source, Availability.AVAILABLE, Optional.empty());
            reports.put(source, new SelectionReport(List.of(success), source, false));
        }
        return Collections.unmodifiableMap(reports);
    }

    /** Returns the immutable report for a successful first candidate. */
    private static SelectionReport firstChoice(Source source) {
        return FIRST_CHOICES.get(source);
    }

    /** Describes a backend that was discovered but could not start. */
    static SourceInfo rejection(Source source, SiliconRandomException error) {
        Availability status =
                error instanceof RandomGenerationException
                        ? Availability.PROBE_FAILED
                        : source.info().availability();
        // Discovery can succeed even when creation of an individual reader later fails.
        if (status == Availability.AVAILABLE) status = Availability.PROBE_FAILED;
        return new SourceInfo(
                source,
                source.type(),
                status,
                source == Source.JDK ? Backend.JCA : Backend.FFM,
                source.isHardware() ? 64 : 0,
                Optional.ofNullable(error.getMessage()));
    }

    /**
     * Preserves attempt order while deferring exceptions for known discovery rejections.
     *
     * @param <T> generator type
     * @param config immutable generator policy
     * @param listener callbacks for the generator
     * @param factories backend factories in source selection order
     * @param factoryForResult constructor for the selected generator
     * @return a generator bound to the selected backend
     */
    @SuppressWarnings("java:S1141")
    public static <T> T select(
            RandomConfig config,
            RandomListener listener,
            Function<Source, Supplier<Reader>> factories,
            Factory<T> factoryForResult) {
        var attempts = new ArrayList<SelectionAttempt>();
        var failures = new ArrayList<Supplier<SiliconRandomException>>();
        Map<Source, Reader> stalled = Map.of();
        for (Source source : config.sources()) {
            var factory = factories.apply(source);
            if (factory instanceof Discovery.Rejected rejected) {
                attempts.add(rejected.attempt());
                failures.add(rejected::exception);
                listener.onSourceUnavailable(rejected.info());
                continue;
            }
            Reader reader;
            try {
                reader = factory.get();
                if (config.probeOnCreation()) {
                    try {
                        Engine.checkStartup(source, reader, config);
                    } catch (RetryLimitExceededException | GenerationTimeoutException exhausted) {
                        if (config.dynamicFallback()
                                && config.startupCheck() != StartupCheck.EXTENDED
                                && HardwarePair.PAIRS.containsKey(source)) {
                            if (stalled.isEmpty()) stalled = new EnumMap<>(Source.class);
                            stalled.put(source, reader);
                        }
                        throw exhausted;
                    }
                }
            } catch (HardwareFailureException fault) {
                throw fault;
            } catch (SiliconRandomException e) {
                failures.add(() -> e);
                var info = rejection(source, e);
                attempts.add(new SelectionAttempt(source, info.availability(), info.diagnostic()));
                listener.onSourceUnavailable(info);
                continue;
            }
            var report = firstChoice(source);
            if (!attempts.isEmpty()) {
                attempts.add(report.attempts().getFirst());
                report = new SelectionReport(attempts, source, true);
            }
            var pair = HardwarePair.resolve(config, source, reader, factories, stalled, listener);
            Events.selection(source, report.usedFallback());
            listener.onSourceSelected(source);
            return factoryForResult.create(
                    config,
                    report,
                    new Engine(source, reader, config, listener, pair));
        }
        if (failures.size() == 1) throw failures.getFirst().get();
        var error =
                new NoAvailableSourceException(
                        config.sources().getLast(), "No source available: " + attempts);
        failures.forEach(failure -> error.addSuppressed(failure.get()));
        throw error;
    }
}
