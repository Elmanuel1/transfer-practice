package com.example.transfers.apis.exchangerate;

import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Deletes the old copy of each changed rate. When that keeps failing, the copy still expires by itself. */
@Slf4j
@Component
@RequiredArgsConstructor
class ExchangeRateInvalidation {

    private static final RetryTemplate RETRY = new RetryTemplate(RetryPolicy.builder()
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .multiplier(2)
            .build());

    private final ExchangeRateCache cache;
    private final ExchangeRateMetrics metrics;

    void run(List<ExchangeRate> changed) {
        for (ExchangeRate rate : changed) {
            try {
                RETRY.invoke(() -> cache.delete(rate.from(), rate.to()));
            } catch (DataAccessException exception) {
                metrics.invalidationFailed();
                log.warn("The old rate from {} to {} is used until it expires", rate.from(), rate.to(), exception);
            }
        }
    }
}
