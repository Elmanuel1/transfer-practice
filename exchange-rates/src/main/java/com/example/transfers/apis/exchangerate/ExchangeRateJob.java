package com.example.transfers.apis.exchangerate;

import com.example.transfers.clients.CacheResult.Unavailable;
import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.clients.ExchangeRateProvider;
import com.example.transfers.models.exchangerate.ExchangeRate;
import com.example.transfers.services.exchangerate.ExchangeRateService;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Two copies of this app save each rate twice, which does no harm. */
@Slf4j
@Component
@RequiredArgsConstructor
class ExchangeRateJob {

    private final ExchangeRateProvider provider;
    private final ExchangeRateService rates;
    private final ExchangeRateCache cache;
    private final ExchangeRateMetrics metrics;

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
            metrics.saved(fetched);
            if (cache.deleteAll(fetched) instanceof Unavailable(RuntimeException cause)) {
                metrics.invalidationFailed();
                log.warn("The old rates in the cache are used until they expire", cause);
            }
            log.info("Fetched {} exchange rates", fetched.size());
        } catch (RuntimeException exception) {
            log.error("The exchange rates were not fetched, the next run tries again", exception);
        }
    }
}
