package com.example.transfers.clients;

import com.example.transfers.config.ExchangeRateProperties;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** The key is exchange-rate:USD:EUR. The value is the rate, when it was published and when it was fetched. */
@Slf4j
@Component
@RequiredArgsConstructor
class RedisExchangeRateCache implements ExchangeRateCache {

    private final StringRedisTemplate redis;
    private final ExchangeRateProperties properties;

    @Override
    public Lookup find(Currency from, Currency to) {
        try {
            String value = redis.opsForValue().get(key(from, to));
            if (value == null) {
                return new Lookup.Missing();
            }
            String[] parts = value.split(" ");
            return new Lookup.Found(
                    new ExchangeRate(from, to, new BigDecimal(parts[0]), Instant.parse(parts[1]), Instant.parse(parts[2])));
        } catch (DataAccessException exception) {
            return new Lookup.Unavailable(exception);
        }
    }

    @Override
    public void save(ExchangeRate rate) {
        try {
            redis.opsForValue()
                    .set(
                            key(rate.from(), rate.to()),
                            rate.rate().toPlainString() + " " + rate.publishedAt() + " " + rate.fetchedAt(),
                            properties.cacheFor());
        } catch (DataAccessException exception) {
            log.warn("Redis is not available, the exchange rate is not cached", exception);
        }
    }

    @Override
    public void deleteAll(List<ExchangeRate> rates) {
        redis.delete(rates.stream().map(rate -> key(rate.from(), rate.to())).toList());
    }

    private static String key(Currency from, Currency to) {
        return "exchange-rate:" + from + ":" + to;
    }
}
