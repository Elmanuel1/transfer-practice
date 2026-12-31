package com.example.transfers.database;

import com.example.transfers.exception.OpenTransactionException;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Everything inside an {@code inTransaction} block is saved together, or not at all. When it returns, the save is final. So
 * it throws inside another transaction, because undoing that one would undo this one too.
 */
@Component
public class Database {

    private final TransactionTemplate transactions;

    public Database(PlatformTransactionManager manager) {
        transactions = new TransactionTemplate(manager);
        // Each statement sees what others have saved by then, whatever the default of the database is.
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public <T> T inTransaction(Function<DbTransaction, T> work) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new OpenTransactionException();
        }
        DbTransaction tx = new DbTransaction();
        try {
            return transactions.execute(status -> {
                T result = work.apply(tx);
                tx.workDone();
                return result;
            });
        } finally {
            tx.runAfterCommit();
        }
    }

    /** Returns values that must not be used before they are saved. */
    public <T> List<Committed<T>> commitAll(Function<DbTransaction, List<T>> work) {
        long startedAt = System.nanoTime();
        return inTransaction(work).stream().map(saved -> new Committed<>(saved, startedAt)).toList();
    }

    /** Returns the same for work that does not have such a value in each place of its list. */
    public <T> List<Optional<Committed<T>>> commitEach(Function<DbTransaction, List<Optional<T>>> work) {
        long startedAt = System.nanoTime();
        return inTransaction(work).stream()
                .map(saved -> saved.map(value -> new Committed<>(value, startedAt)))
                .toList();
    }

    public void inTransaction(Consumer<DbTransaction> work) {
        inTransaction(tx -> {
            work.accept(tx);
            return true;
        });
    }
}
