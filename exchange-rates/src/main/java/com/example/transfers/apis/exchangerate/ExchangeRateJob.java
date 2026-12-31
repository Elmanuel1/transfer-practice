package com.example.transfers.apis.exchangerate;

import com.example.transfers.clients.CacheResult.Unavailable;
import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.clients.ExchangeRateProvider;
import com.example.transfers.config.Job;
import com.example.transfers.config.RateSourceProperties;
import com.example.transfers.config.Metrics;
import com.example.transfers.exception.NoUsableExchangeRateException;
import com.example.transfers.models.exchangerate.ExchangeRate;
import com.example.transfers.services.exchangerate.ExchangeRateService;
import io.micrometer.core.instrument.Counter;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Slf4j
@Component
class ExchangeRateJob implements Job {

    private final RateSourceProperties source;
    private final ExchangeRateProvider provider;
    private final ExchangeRateService exchangeRateService;
    private final ExchangeRateCache cache;
    private final Metrics metrics;
    private final Counter failedInvalidations;

    // The oldest one, so one pair that the provider stopped updating shows too.
    private final AtomicReference<@Nullable Instant> oldestPublished = new AtomicReference<>();

    ExchangeRateJob(RateSourceProperties source, ExchangeRateProvider provider, ExchangeRateService exchangeRateService, ExchangeRateCache cache, Metrics metrics) {
        this.source = source;
        this.provider = provider;
        this.exchangeRateService = exchangeRateService;
        this.cache = cache;
        this.metrics = metrics;
        failedInvalidations = metrics.counter(
                "exchange.rates.invalidation.failures",
                "Fetches after which the old rates could not be deleted from the cache");
    }

    @Override
    public String name() {
        return "exchange-rates";
    }

    @Override
    public Duration every() {
        return source.fetchEvery();
    }

    @Override
    public WithoutRedis withoutRedis() {
        // Fetching twice does no harm. Not fetching would stop the quotes.
        return WithoutRedis.RUN;
    }

    @Override
    public void run() {
        List<ExchangeRate> fetched = provider.fetchAll(Instant.now());
        if (fetched.isEmpty()) {
            throw new NoUsableExchangeRateException();
        }
        // Saved first: a lookup between a delete and the save would put the old rate back in the cache.
        exchangeRateService.save(fetched);
        Instant oldest = Collections.min(fetched.stream().map(ExchangeRate::publishedAt).toList());
        // Sent from the first save on. After a restart nothing here knows how old the rates are, and a guess could hide
        // an outage.
        if (oldestPublished.getAndSet(oldest) == null) {
            metrics.age(
                    "exchange.rates.age",
                    "Time since the provider published the oldest of the rates in use",
                    () -> Objects.requireNonNull(oldestPublished.get()));
        }
        if (cache.deleteAll(fetched) instanceof Unavailable(RuntimeException cause)) {
            failedInvalidations.increment();
            log.warn("The old rates in the cache are used until they expire", cause);
        }
        log.info("Fetched {} exchange rates", fetched.size());
    }
}
