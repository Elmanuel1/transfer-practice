package com.example.ledger.models.ledger;

/** What a caller asks the ledger about one request, and what the ledger may change to answer. */
public sealed interface LedgerQuestion {

    LedgerRequest request();

    /** Records the request, unless it was recorded or refused before. */
    record ToRecord(LedgerRequest request) implements LedgerQuestion {}
}
