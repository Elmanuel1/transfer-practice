package com.example.transfers.clients;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.util.List;
import java.util.Optional;

/** Copies of the newest rates, each for a short time. The database has the real ones. */
public interface ExchangeRateCache {

    /** Empty when there is no copy, or when the cache is down. */
    Optional<ExchangeRate> find(Currency from, Currency to);

    /** Does nothing when the cache is down: the next lookup reads the database again. */
    void save(ExchangeRate rate);

    /** Fails when the cache is down, because an old copy can still be in it. */
    void deleteAll(List<ExchangeRate> rates);
}
