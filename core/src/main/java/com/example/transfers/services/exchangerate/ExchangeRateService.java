package com.example.transfers.services.exchangerate;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface ExchangeRateService {

    /** Always above zero and below a million, with at most the 18 decimals that a quote stores. */
    BigDecimal find(Currency from, Currency to, Instant now);

    /** Their copies in the cache are old from here on. */
    void save(List<ExchangeRate> fetched);
}
