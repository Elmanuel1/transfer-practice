package com.example.transfers.database;

import java.util.ArrayList;
import java.util.List;

/**
 * Proof that a database transaction is open. Only {@link Database} creates one, so a method that takes it cannot be
 * called outside a transaction. Use it only inside the block that received it.
 */
public final class DbTransaction {

    private final List<Runnable> afterCommit = new ArrayList<>();
    private boolean workDone;

    DbTransaction() {}

    /**
     * Runs a log line or a counter after the commit, and never when the work failed. It also runs when the commit ends with an
     * error, because everything can be saved all the same, and a repeat then changes nothing and tells nobody.
     */
    public void afterCommit(Runnable action) {
        afterCommit.add(action);
    }

    void workDone() {
        workDone = true;
    }

    void runAfterCommit() {
        if (workDone) {
            afterCommit.forEach(Runnable::run);
        }
    }
}
