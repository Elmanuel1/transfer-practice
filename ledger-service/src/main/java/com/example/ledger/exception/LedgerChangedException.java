package com.example.ledger.exception;

/** Something else changed the ledger while a group was worked out. Nothing of the group is saved, and a repeat can help. */
public final class LedgerChangedException extends RuntimeException {

    public enum Changed {
        BALANCES,
        TRANSFERS
    }

    public LedgerChangedException(Changed changed, int size) {
        super("The %s changed while a group with %d of them was worked out".formatted(changed, size));
    }
}
