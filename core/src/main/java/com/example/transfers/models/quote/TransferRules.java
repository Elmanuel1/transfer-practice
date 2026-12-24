package com.example.transfers.models.quote;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.jspecify.annotations.Nullable;

/** The settings of a quote. The last one is for a customer who gives no limit. */
public record TransferRules(
        BigDecimal feeRate, Duration quoteValidFor, int maxDaysAhead, @Nullable BigDecimal defaultMaxRateChangePercent) {

    public Instant quoteExpiry(Instant now) {
        return now.plus(quoteValidFor).truncatedTo(ChronoUnit.MILLIS);
    }
}
