package com.example.transfers.clients;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.util.List;

/** Copies of the newest rates, each for a short time. The database has the real ones. */
public interface ExchangeRateCache {

    Lookup find(Currency from, Currency to);

    /** A failure is only logged: the next lookup reads the database again. */
    void save(ExchangeRate rate);

    /** Fails when the cache is down, because an old copy can still be in it. */
    void deleteAll(List<ExchangeRate> rates);

    sealed interface Lookup {

        record Found(ExchangeRate rate) implements Lookup {}

        record Missing() implements Lookup {}

        record Unavailable(RuntimeException cause) implements Lookup {}
    }
}
