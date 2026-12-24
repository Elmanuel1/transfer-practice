package com.example.transfers.database;

import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Everything inside an {@code inTransaction} block is saved together, or not at all. */
@Component
public class Database {

    private final TransactionTemplate transactions;

    public Database(PlatformTransactionManager manager) {
        transactions = new TransactionTemplate(manager);
    }

    public <T> T inTransaction(Function<DbTransaction, T> work) {
        return transactions.execute(status -> work.apply(new DbTransaction()));
    }

    public void inTransaction(Consumer<DbTransaction> work) {
        transactions.executeWithoutResult(status -> work.accept(new DbTransaction()));
    }
}
