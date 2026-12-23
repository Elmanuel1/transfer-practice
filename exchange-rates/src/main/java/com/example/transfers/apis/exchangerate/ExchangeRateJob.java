package com.example.transfers.apis.exchangerate;

import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.clients.ExchangeRateProvider;
import com.example.transfers.models.exchangerate.ExchangeRate;
import com.example.transfers.services.exchangerate.ExchangeRateService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Two copies of this app save each rate twice, which does no harm. */
@Slf4j
@Component
@RequiredArgsConstructor
class ExchangeRateJob {

    private static final RetryTemplate RETRY = new RetryTemplate(RetryPolicy.builder()
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .multiplier(2)
            .build());

    private final ExchangeRateProvider provider;
    private final ExchangeRateService rates;
    private final ExchangeRateCache cache;
    private final ExchangeRateMetrics metrics;

    @Scheduled(fixedDelayString = "${exchange-rates.fetch-every}")
    void fetch() {
        try {
            Instant now = Instant.now();
            List<ExchangeRate> fetched = provider.fetchAll(now);
            // Saved first: a lookup between a delete and the save would put the old rate back in the cache.
            List<ExchangeRate> changed = rates.save(fetched);
            if (!fetched.isEmpty()) {
                metrics.saved(now);
            }
            for (ExchangeRate rate : changed) {
                try {
                    RETRY.invoke(() -> cache.delete(rate.from(), rate.to()));
                } catch (DataAccessException exception) {
                    metrics.invalidationFailed();
                    log.warn("The old rate from {} to {} is used until it expires", rate.from(), rate.to(), exception);
                }
            }
            log.info("Fetched {} exchange rates, {} changed", fetched.size(), changed.size());
        } catch (RuntimeException exception) {
            log.error("The exchange rates were not fetched, the next run tries again", exception);
        }
    }
}
