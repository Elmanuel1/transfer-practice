package com.example.transfers.clients;

import com.example.transfers.config.ExchangeRateProperties;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.util.List;
import org.springframework.stereotype.Component;

/** One copy per pair of currencies. In Redis its key is exchange-rate:USD:EUR. */
@Component
class RedisExchangeRateCache implements ExchangeRateCache {

    private final Cache<ExchangeRate> copies;

    RedisExchangeRateCache(CacheFactory factory, ExchangeRateProperties properties) {
        copies = factory.create("exchange-rate", properties.cacheFor(), new ExchangeRateFormat());
    }

    @Override
    public CacheResult.Read<ExchangeRate> find(Currency from, Currency to) {
        return copies.find(key(from, to));
    }

    @Override
    public CacheResult.Write save(ExchangeRate rate) {
        return copies.save(key(rate.from(), rate.to()), rate);
    }

    @Override
    public CacheResult.Write deleteAll(List<ExchangeRate> rates) {
        return copies.deleteAll(
                rates.stream().map(rate -> key(rate.from(), rate.to())).toList());
    }

    private static String key(Currency from, Currency to) {
        return from + ":" + to;
    }
}
