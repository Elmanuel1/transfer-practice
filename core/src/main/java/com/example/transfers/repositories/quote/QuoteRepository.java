package com.example.transfers.repositories.quote;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.quote.Quote;
import java.util.Optional;

public interface QuoteRepository {

    Quote findById(String id);

    /** Holds the row lock until the transaction ends, so two requests for one quote run one after the other. */
    Quote findByIdForUpdate(DbTransaction tx, String id);

    Optional<Quote> findByAccountIdAndIdempotencyKey(String accountId, String idempotencyKey);

    /** Throws RequestInProgressException when the account already used the key. One statement needs no transaction. */
    void insert(Quote quote);
}
