package com.example.transfers.models.ledger;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

/** One side of a ledger transaction. Money out of the account is negative. */
public record LedgerEntry(String accountId, BigDecimal amount, Currency currency) {

    public LedgerEntry negated() {
        return new LedgerEntry(accountId, amount.negate(), currency);
    }
}
