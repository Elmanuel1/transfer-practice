package com.example.transfers.services.exchangerate;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public interface ExchangeRateService {

    /** Always above zero and below a million, with at most the 18 decimals that a quote stores. */
    BigDecimal find(Currency from, Currency to, Instant now);

    /** Returns those with another rate than before. Their copies in the cache are old now. */
    List<ExchangeRate> save(List<ExchangeRate> fetched);
}
