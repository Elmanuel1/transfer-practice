package com.example.ledger.exception;

/** Something else changed a balance before a batch was saved. Nothing of the batch is saved, and a repeat can help. */
public final class LedgerChangedException extends RuntimeException {

    public LedgerChangedException(int balances) {
        super("One of %d balances changed before a batch was saved".formatted(balances));
    }
}
