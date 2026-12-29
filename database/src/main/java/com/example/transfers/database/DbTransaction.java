package com.example.transfers.database;

import java.util.ArrayList;
import java.util.List;

/**
 * Proof that a database transaction is open. Only {@link Database} creates one, so a method that takes it cannot be
 * called outside a transaction. Use it only inside the block that received it.
 */
public final class DbTransaction {

    private final List<Runnable> afterCommit = new ArrayList<>();

    DbTransaction() {}

    /** Runs this once everything is saved, and never when the transaction fails: a log line or a counter tells what is final. */
    public void afterCommit(Runnable action) {
        afterCommit.add(action);
    }

    void committed() {
        afterCommit.forEach(Runnable::run);
    }
}
