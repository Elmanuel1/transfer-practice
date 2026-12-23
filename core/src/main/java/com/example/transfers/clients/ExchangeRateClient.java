package com.example.transfers.clients;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

public interface ExchangeRateClient {

    /** Always above zero. The rate can be different on every call. */
    BigDecimal findExchangeRate(Currency from, Currency to);
}
