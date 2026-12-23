package com.example.transfers.repositories.exchangerate;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.util.List;
import java.util.Optional;

public interface ExchangeRateRepository {

    Optional<ExchangeRate> findNewest(Currency from, Currency to);

    /** Needs no transaction: the rates do not depend on each other. */
    void insertAll(List<ExchangeRate> rates);
}
