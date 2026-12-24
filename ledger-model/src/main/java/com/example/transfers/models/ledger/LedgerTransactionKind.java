package com.example.transfers.models.ledger;

public enum LedgerTransactionKind {
    HOLD,
    POST,
    CANCEL,
    REVERSE,
    /** Money between two customer accounts. It is final at once, so it needs no hold. */
    MOVE
}
