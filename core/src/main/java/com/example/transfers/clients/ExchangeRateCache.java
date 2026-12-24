package com.example.transfers.clients;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.util.List;
import org.springframework.lang.CheckReturnValue;

/** Copies of the newest rates, each for a short time. The database has the real ones. */
@CheckReturnValue
public interface ExchangeRateCache {

    CacheResult.Read<ExchangeRate> find(Currency from, Currency to);

    CacheResult.Write save(ExchangeRate rate);

    /** Tries a few times: an old copy that stays would be used until it expires. */
    CacheResult.Write deleteAll(List<ExchangeRate> rates);
}
