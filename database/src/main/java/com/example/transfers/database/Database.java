package com.example.transfers.database;

import java.util.function.Consumer;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Everything inside an {@code inTransaction} block is saved together, or not at all. */
@Component
@RequiredArgsConstructor
public class Database {

    private final TransactionTemplate transactions;

    public <T> T inTransaction(Function<DbTransaction, T> work) {
        return transactions.execute(status -> work.apply(new DbTransaction()));
    }

    /** For a caller that must not use the result before it is saved. */
    public <T> Committed<T> commit(Function<DbTransaction, T> work) {
        return new Committed<>(inTransaction(work));
    }

    public void inTransaction(Consumer<DbTransaction> work) {
        transactions.executeWithoutResult(status -> work.accept(new DbTransaction()));
    }
}
