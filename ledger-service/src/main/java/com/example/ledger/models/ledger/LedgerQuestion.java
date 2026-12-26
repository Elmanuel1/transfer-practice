package com.example.ledger.models.ledger;

/** What a caller wants to know about a request, and what the ledger may do to find out. */
public sealed interface LedgerQuestion {

    LedgerRequest request();

    /** Records the request, unless it was recorded or refused before. */
    record ToRecord(LedgerRequest request) implements LedgerQuestion {}
}
