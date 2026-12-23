package com.example.transfers.services.exchangerate;

import com.example.transfers.clients.ExchangeRateCache;
import com.example.transfers.config.ExchangeRateProperties;
import com.example.transfers.database.Database;
import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.exception.MissingExchangeRateException;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import com.example.transfers.repositories.exchangerate.ExchangeRateRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class ExchangeRateServiceImpl implements ExchangeRateService {

    private final ExchangeRateRepository rates;
    private final ExchangeRateCache cache;
    private final Database database;
    private final ExchangeRateProperties properties;

    @Override
    public BigDecimal find(Currency from, Currency to, Instant now) {
        // Too old in the cache is not the end: the database can have a newer one.
        Optional<ExchangeRate> cached =
                cache.find(from, to).filter(rate -> !rate.isTooOldAt(now, properties.maxAge()));
        if (cached.isPresent()) {
            return cached.get().rate();
        }
        ExchangeRate newest = rates.findNewest(from, to)
                .orElseThrow(() -> new MissingExchangeRateException(from.name(), to.name()));
        if (newest.isTooOldAt(now, properties.maxAge())) {
            throw new ExchangeRatesUnavailableException(from.name(), to.name(), newest.fetchedAt());
        }
        cache.save(newest);
        return newest.rate();
    }

    @Override
    public List<ExchangeRate> save(List<ExchangeRate> fetched) {
        List<ExchangeRate> changed = fetched.stream()
                .filter(rate -> rates.findNewest(rate.from(), rate.to())
                        .filter(rate::hasSameRateAs)
                        .isEmpty())
                .toList();
        database.inTransaction(tx -> {
            rates.insertAll(tx, fetched);
        });
        return changed;
    }
}
