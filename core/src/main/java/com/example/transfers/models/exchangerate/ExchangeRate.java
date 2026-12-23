package com.example.transfers.models.exchangerate;

import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;

/** What one unit of a currency was worth in another one when the provider published it. */
public record ExchangeRate(Currency from, Currency to, BigDecimal rate, Instant publishedAt, Instant fetchedAt) {

    private static final int MAX_DECIMALS = 18;

    // No real pair comes near it. Below it, the largest amount still converts to one that the tables can store.
    private static final BigDecimal RATE_MUST_BE_BELOW = BigDecimal.valueOf(1_000_000);

    // The clocks of two companies differ a little. A time further ahead would keep a rate the newest for too long.
    private static final Duration CLOCKS_DIFFER_BY = Duration.ofMinutes(1);

    public ExchangeRate {
        if (publishedAt.isAfter(fetchedAt.plus(CLOCKS_DIFFER_BY))) {
            throw new ExchangeRatesUnavailableException(publishedAt);
        }
        if (rate.signum() <= 0
                || rate.compareTo(RATE_MUST_BE_BELOW) >= 0
                || rate.stripTrailingZeros().scale() > MAX_DECIMALS) {
            throw new ExchangeRatesUnavailableException(rate);
        }
    }

    /** An old rate can be far from the real one, so it is no longer used. */
    public boolean isTooOldAt(Instant now, Duration maxAge) {
        return publishedAt.plus(maxAge).isBefore(now);
    }
}
