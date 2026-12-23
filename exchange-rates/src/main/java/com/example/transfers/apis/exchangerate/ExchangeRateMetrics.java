package com.example.transfers.apis.exchangerate;

import com.example.transfers.models.exchangerate.ExchangeRate;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.TimeGauge;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

@Component
class ExchangeRateMetrics {

    private final Counter failedInvalidations;

    // The oldest one, so one pair that the provider stopped updating shows too. Until the first save, the start: an app that never gets a rate must show too.
    private final AtomicReference<Instant> oldestPublished = new AtomicReference<>(Instant.now());

    ExchangeRateMetrics(MeterRegistry registry) {
        failedInvalidations = Counter.builder("exchange.rates.invalidation.failures")
                .description("Fetches after which the old rates could not be deleted from the cache")
                .register(registry);
        TimeGauge.builder(
                        "exchange.rates.age",
                        oldestPublished,
                        TimeUnit.MILLISECONDS,
                        published -> Duration.between(published.get(), Instant.now()).toMillis())
                .description("Time since the provider published the oldest of the rates in use")
                .register(registry);
    }

    void invalidationFailed() {
        failedInvalidations.increment();
    }

    void saved(List<ExchangeRate> rates) {
        rates.stream().map(ExchangeRate::publishedAt).min(Comparator.naturalOrder()).ifPresent(oldestPublished::set);
    }
}
