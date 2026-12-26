package com.example.transfers.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Ask for each metric once. It is sent from then on. Ask for a counter in a constructor, so an alarm can tell zero from
 * missing, and for an age once there is a moment to count from.
 */
@Component
@RequiredArgsConstructor
public class Metrics {

    private final MeterRegistry registry;

    /** The tags are pairs of a name and a value, to tell counters with the same name apart. */
    public Counter counter(String name, String description, String... tags) {
        return Counter.builder(name).description(description).tags(tags).register(registry);
    }

    /** Times something, with a histogram whose limits are settings of the app. */
    public Timer timer(String name, String description, String... tags) {
        return Timer.builder(name).description(description).tags(tags).register(registry);
    }

    /** Collects sizes, with a histogram whose limits are settings of the app. */
    public DistributionSummary distribution(String name, String description) {
        return DistributionSummary.builder(name).description(description).register(registry);
    }

    /** Sends a value that goes up and down, which is read again each time. */
    public void value(String name, String description, Supplier<Number> value, String... tags) {
        Gauge.builder(name, value).description(description).tags(tags).register(registry);
    }

    /** Sends the time since a moment, which is read again each time. A moment in the future, by the clock of another app, is 0. */
    public void age(String name, String description, Supplier<Instant> since, String... tags) {
        TimeGauge.builder(
                        name,
                        () -> Math.max(0, Duration.between(since.get(), Instant.now()).toMillis()),
                        TimeUnit.MILLISECONDS)
                .description(description)
                .tags(tags)
                .register(registry);
    }
}
