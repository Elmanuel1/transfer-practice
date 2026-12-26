package com.example.ledgerreader.models.ledger;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * One line of a statement.
 *
 * @param amount negative for a debit
 * @param other who the money went to or came from
 */
public record LedgerEntry(
        long id, String product, String clientId, Instant time, String description, BigDecimal amount, Currency currency, Party other) {

    public LedgerEntry {
        amount = currency.exact(amount);
    }
}
