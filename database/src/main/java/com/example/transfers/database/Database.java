package com.example.transfers.database;

import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Everything inside an {@code inTransaction} or a {@code commit} block is saved together, or not at all. */
@Component
public class Database {

    private final TransactionTemplate transactions;
    private final TransactionTemplate ownTransactions;

    public Database(PlatformTransactionManager manager) {
        transactions = new TransactionTemplate(manager);
        ownTransactions = new TransactionTemplate(manager);
        ownTransactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        ownTransactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T inTransaction(Function<DbTransaction, T> work) {
        return transactions.execute(status -> work.apply(new DbTransaction()));
    }

    /**
     * For a caller that must not use the result before it is saved. It never joins an open transaction, because that one
     * could still be undone. Each statement sees what others have committed by then, whatever the default of the database.
     */
    public <T> Committed<T> commit(Function<DbTransaction, T> work) {
        return new Committed<>(ownTransactions.execute(status -> work.apply(new DbTransaction())));
    }

    public void inTransaction(Consumer<DbTransaction> work) {
        transactions.executeWithoutResult(status -> work.accept(new DbTransaction()));
    }
}
