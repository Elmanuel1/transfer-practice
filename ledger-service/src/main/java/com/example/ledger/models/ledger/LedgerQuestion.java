package com.example.ledger.models.ledger;

/** What a caller asks the ledger about one request, and what the ledger may change to answer. */
public sealed interface LedgerQuestion {

    LedgerRequest request();

    void addTo(Batch batch);

    /** Records the request, unless it was recorded or refused before. */
    record ToRecord(LedgerRequest request) implements LedgerQuestion {

        @Override
        public void addTo(Batch batch) {
            batch.record(request);
        }
    }

    /** Moves no money, and can close a missing pay or send, which is then refused for good, also when it still arrives. */
    record ToConfirm(LedgerRequest request, boolean closeIfMissing) implements LedgerQuestion {

        @Override
        public void addTo(Batch batch) {
            batch.confirm(request, closeIfMissing);
        }
    }
}
