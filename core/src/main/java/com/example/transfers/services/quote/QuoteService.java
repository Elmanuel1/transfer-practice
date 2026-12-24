package com.example.transfers.services.quote;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import java.math.BigDecimal;
import java.time.Instant;

public interface QuoteService {

    /**
     * Prices an order at the exchange rate of this moment, and decides where its money would go: to one of our accounts,
     * or to someone outside, through the bank of the sender's account. No money moves.
     */
    Quote create(String idempotencyKey, TransferOrder order, Instant now);

    Quote find(String id);

    /** A second request for the same quote waits here until the transaction of the first one ends. */
    Quote findForUpdate(DbTransaction tx, String id);

    /** The rate of this moment, from what is sent to what is received. */
    BigDecimal findExchangeRate(TransferOrder order, Instant now);
}
