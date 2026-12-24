package com.example.transfers.config;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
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

    /** Sends the time since that moment, in milliseconds. The moment is read again each time. */
    public void age(String name, String description, Supplier<Instant> since) {
        TimeGauge.builder(
                        name,
                        () -> Duration.between(since.get(), Instant.now()).toMillis(),
                        TimeUnit.MILLISECONDS)
                .description(description)
                .register(registry);
    }
}
