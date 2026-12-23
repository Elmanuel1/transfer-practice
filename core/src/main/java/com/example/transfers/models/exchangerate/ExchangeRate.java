package com.example.transfers.models.exchangerate;

import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

/** What one unit of a currency was worth in another one when we fetched it. */
public record ExchangeRate(Currency from, Currency to, BigDecimal rate, Instant fetchedAt) {

    private static final int MAX_DECIMALS = 18;

    // No real pair comes near it. Below it, the largest amount still converts to one that the tables can store.
    private static final BigDecimal RATE_MUST_BE_BELOW = BigDecimal.valueOf(1_000_000);

    public ExchangeRate {
        if (rate.signum() <= 0
                || rate.compareTo(RATE_MUST_BE_BELOW) >= 0
                || rate.stripTrailingZeros().scale() > MAX_DECIMALS) {
            throw new ExchangeRatesUnavailableException(rate);
        }
    }

    /** An old rate can be far from the real one, so it is no longer used. */
    public boolean isTooOldAt(Instant now, Duration maxAge) {
        return fetchedAt.plus(maxAge).isBefore(now);
    }

    public boolean hasSameRateAs(ExchangeRate other) {
        return rate.compareTo(other.rate) == 0;
    }
}
