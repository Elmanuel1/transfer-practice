package com.example.ledger.models.ledger;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

public record Amount(BigDecimal value, Currency currency) {

    public Amount {
        value = currency.exact(value);
    }
}
