package com.example.transfers.clients;

import com.example.transfers.config.ExchangeRateProperties;
import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** The key is exchange-rate:USD:EUR. The value is the rate, when it was published and when it was fetched. */
@Component
@RequiredArgsConstructor
class RedisExchangeRateCache implements ExchangeRateCache {

    private static final RetryTemplate RETRY = new RetryTemplate(RetryPolicy.builder()
            .maxRetries(3)
            .delay(Duration.ofMillis(100))
            .multiplier(2)
            .build());

    private final StringRedisTemplate redis;
    private final ExchangeRateProperties properties;

    @Override
    public CacheResult.Read find(Currency from, Currency to) {
        try {
            String value = redis.opsForValue().get(key(from, to));
            if (value == null) {
                return new CacheResult.Missing();
            }
            String[] parts = value.split(" ");
            return new CacheResult.Found(
                    new ExchangeRate(from, to, new BigDecimal(parts[0]), Instant.parse(parts[1]), Instant.parse(parts[2])));
        } catch (DataAccessException exception) {
            return new CacheResult.Unavailable(exception);
        } catch (NumberFormatException
                | IndexOutOfBoundsException
                | DateTimeParseException
                | ExchangeRatesUnavailableException exception) {
            return new CacheResult.Unreadable(exception);
        }
    }

    @Override
    public CacheResult.Write save(ExchangeRate rate) {
        try {
            redis.opsForValue()
                    .set(
                            key(rate.from(), rate.to()),
                            rate.rate().toPlainString() + " " + rate.publishedAt() + " " + rate.fetchedAt(),
                            properties.cacheFor());
            return new CacheResult.Done();
        } catch (DataAccessException exception) {
            return new CacheResult.Unavailable(exception);
        }
    }

    @Override
    public CacheResult.Write deleteAll(List<ExchangeRate> rates) {
        List<String> keys =
                rates.stream().map(rate -> key(rate.from(), rate.to())).toList();
        try {
            RETRY.invoke(() -> redis.delete(keys));
            return new CacheResult.Done();
        } catch (DataAccessException exception) {
            return new CacheResult.Unavailable(exception);
        }
    }

    private static String key(Currency from, Currency to) {
        return "exchange-rate:" + from + ":" + to;
    }
}
