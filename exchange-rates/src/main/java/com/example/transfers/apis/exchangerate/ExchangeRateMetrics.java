package com.example.transfers.apis.exchangerate;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

@Component
class ExchangeRateMetrics {

    private final Counter failedInvalidations;

    // Until the first save, the time since the start: an app that never gets a rate must show too.
    private final AtomicReference<Instant> lastSaved = new AtomicReference<>(Instant.now());

    ExchangeRateMetrics(MeterRegistry registry) {
        failedInvalidations = Counter.builder("exchange.rates.invalidation.failures")
                .description("Fetches after which the old rates could not be deleted from the cache")
                .register(registry);
        TimeGauge.builder(
                        "exchange.rates.age",
                        lastSaved,
                        TimeUnit.MILLISECONDS,
                        saved -> Duration.between(saved.get(), Instant.now()).toMillis())
                .description("Time since rates were last fetched and saved")
                .register(registry);
    }

    void invalidationFailed() {
        failedInvalidations.increment();
    }

    void saved(Instant at) {
        lastSaved.set(at);
    }
}
