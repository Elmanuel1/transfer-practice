package com.example.ledgerclient.models.ledger;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;

/**
 * One line of a statement.
 *
 * @param clientId the id of the transfer
 * @param amount negative for a debit
 */
public record LedgerEntry(long id, String clientId, Instant time, String description, BigDecimal amount, Currency currency) {

    public LedgerEntry {
        amount = currency.exact(amount);
    }
}
