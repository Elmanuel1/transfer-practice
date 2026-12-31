package com.example.transfers.services.exchangerate;

import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.clients.CacheResult.Found;
import com.example.transfers.clients.CacheResult.Missing;
import com.example.transfers.clients.CacheResult.Unavailable;
import com.example.transfers.clients.CacheResult.Unreadable;
import com.example.transfers.config.ExchangeRateProperties;
import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.exception.MissingExchangeRateException;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import com.example.transfers.repositories.exchangerate.ExchangeRateRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class ExchangeRateServiceImpl implements ExchangeRateService {

    private final ExchangeRateRepository exchangeRateRepository;
    private final ExchangeRateCache cache;
    private final ExchangeRateProperties properties;

    @Override
    public BigDecimal find(Currency from, Currency to, Instant now) {
        return switch (cache.find(from, to)) {
            case Found(ExchangeRate rate) when !rate.isTooOldAt(now, properties.maxAge()) -> rate.rate();
            // Too old in the cache is not the end: the database can have a newer one.
            case Found<ExchangeRate> _, Missing<ExchangeRate> _ -> findInDatabaseAndCache(from, to, now);
            case Unreadable(RuntimeException cause) -> {
                log.warn("The cached exchange rate from {} to {} cannot be read, so it is replaced", from, to, cause);
                yield findInDatabaseAndCache(from, to, now);
            }
            case Unavailable(RuntimeException cause) -> {
                log.warn("The cache is down, the exchange rate from {} to {} comes from the database", from, to, cause);
                yield findInDatabase(from, to, now).rate();
            }
        };
    }

    @Override
    public void save(List<ExchangeRate> fetched) {
        exchangeRateRepository.insertAll(fetched);
    }

    private BigDecimal findInDatabaseAndCache(Currency from, Currency to, Instant now) {
        ExchangeRate newest = findInDatabase(from, to, now);
        if (cache.save(newest) instanceof Unavailable(RuntimeException cause)) {
            log.warn("The cache is down, the exchange rate from {} to {} is not cached", from, to, cause);
        }
        return newest.rate();
    }

    private ExchangeRate findInDatabase(Currency from, Currency to, Instant now) {
        ExchangeRate newest = exchangeRateRepository.findNewest(from, to)
                .orElseThrow(() -> new MissingExchangeRateException(from.name(), to.name()));
        if (newest.isTooOldAt(now, properties.maxAge())) {
            throw new ExchangeRatesUnavailableException(from.name(), to.name(), newest.publishedAt());
        }
        return newest;
    }
}
