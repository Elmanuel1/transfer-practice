package com.example.transfers.apis.exchangerate;

import com.example.transfers.clients.CacheResult.Unavailable;
import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.clients.ExchangeRateProvider;
import com.example.transfers.config.Metrics;
import com.example.transfers.models.exchangerate.ExchangeRate;
import com.example.transfers.services.exchangerate.ExchangeRateService;
import io.micrometer.core.instrument.Counter;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Two copies of this app save each rate twice, which does no harm. */
@Slf4j
@Component
class ExchangeRateJob {

    private final ExchangeRateProvider provider;
    private final ExchangeRateService rates;
    private final ExchangeRateCache cache;
    private final Counter failedInvalidations;

    // The oldest one, so one pair that the provider stopped updating shows too. Until the first save, the start: an app
    // that never gets a rate must show too.
    private final AtomicReference<Instant> oldestPublished = new AtomicReference<>(Instant.now());

    ExchangeRateJob(ExchangeRateProvider provider, ExchangeRateService rates, ExchangeRateCache cache, Metrics metrics) {
        this.provider = provider;
        this.rates = rates;
        this.cache = cache;
        failedInvalidations = metrics.counter(
                "exchange.rates.invalidation.failures",
                "Fetches after which the old rates could not be deleted from the cache");
        metrics.age(
                "exchange.rates.age",
                "Time since the provider published the oldest of the rates in use",
                oldestPublished::get);
    }

    @Scheduled(fixedDelayString = "${exchange-rates.fetch-every}")
    void fetch() {
        try {
            Instant now = Instant.now();
            List<ExchangeRate> fetched = provider.fetchAll(now);
            if (fetched.isEmpty()) {
                log.warn("The provider sent no exchange rate that can be used");
                return;
            }
            // Saved first: a lookup between a delete and the save would put the old rate back in the cache.
            rates.save(fetched);
            fetched.stream().map(ExchangeRate::publishedAt).min(Comparator.naturalOrder()).ifPresent(oldestPublished::set);
            if (cache.deleteAll(fetched) instanceof Unavailable(RuntimeException cause)) {
                failedInvalidations.increment();
                log.warn("The old rates in the cache are used until they expire", cause);
            }
            log.info("Fetched {} exchange rates", fetched.size());
        } catch (RuntimeException exception) {
            log.error("The exchange rates were not fetched, the next run tries again", exception);
        }
    }
}
