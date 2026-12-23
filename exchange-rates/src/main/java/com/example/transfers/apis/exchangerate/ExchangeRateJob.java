package com.example.transfers.apis.exchangerate;

import com.example.transfers.clients.CacheResult.Unavailable;
import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.clients.ExchangeRateProvider;
import com.example.transfers.clients.FetchLease;
import com.example.transfers.clients.FetchLease.Result.HeldByAnotherCopy;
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

/** Of several copies of this app, the one that takes the lease fetches. */
@Slf4j
@Component
class ExchangeRateJob {

    private final FetchLease lease;
    private final ExchangeRateProvider provider;
    private final ExchangeRateService rates;
    private final ExchangeRateCache cache;
    private final Counter failedFetches;
    private final Counter failedInvalidations;

    // The oldest one, so one pair that the provider stopped updating shows too. Until the first save, the start: an app
    // that never gets a rate must show too.
    private final AtomicReference<Instant> oldestPublished = new AtomicReference<>(Instant.now());

    ExchangeRateJob(FetchLease lease, ExchangeRateProvider provider, ExchangeRateService rates, ExchangeRateCache cache, Metrics metrics) {
        this.lease = lease;
        this.provider = provider;
        this.rates = rates;
        this.cache = cache;
        failedFetches = metrics.counter(
                "exchange.rates.fetch.failures", "Fetches after which no new exchange rate was saved");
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
            FetchLease.Result turn = lease.take();
            if (turn instanceof HeldByAnotherCopy) {
                log.debug("Another copy fetches the exchange rates this time");
                return;
            }
            if (turn instanceof FetchLease.Result.Unavailable(RuntimeException cause)) {
                // Fetching twice does no harm. Not fetching would stop the quotes.
                log.warn("Redis is down, so every copy of this app fetches the exchange rates", cause);
            }
            Instant now = Instant.now();
            List<ExchangeRate> fetched = provider.fetchAll(now);
            if (fetched.isEmpty()) {
                failedFetches.increment();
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
            failedFetches.increment();
            log.error("The exchange rates were not fetched, the next run tries again", exception);
        }
    }
}
