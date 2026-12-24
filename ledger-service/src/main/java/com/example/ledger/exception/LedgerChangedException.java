package com.example.ledger.exception;

/** Something else changed the ledger before a batch was saved. Nothing of the batch is saved, and a repeat can help. */
public final class LedgerChangedException extends RuntimeException {

    public enum Changed {
        BALANCES,
        TRANSFERS
    }

    public LedgerChangedException(Changed changed, int size) {
        super("The %s changed before a batch with %d of them was saved".formatted(changed, size));
    }
}
