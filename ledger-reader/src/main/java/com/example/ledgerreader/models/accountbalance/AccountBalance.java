package com.example.ledgerreader.models.accountbalance;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.util.Optional;

/**
 * The money of a customer in one currency.
 *
 * @param available what the customer can spend
 * @param posted also counts the payments that wait with us. Empty when nobody asked for it
 */
public record AccountBalance(Currency currency, BigDecimal available, Optional<BigDecimal> posted) {

    public AccountBalance {
        available = currency.exact(available);
        posted = posted.map(currency::exact);
    }
}
