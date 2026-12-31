package com.example.ledger.models.ledger;

/** Says what the ledger has to do with one request. */
public sealed interface LedgerCommand {

    LedgerRequest request();

    void addTo(Batch batch);

    /** Records the request, unless it was recorded or refused before. */
    record Record(LedgerRequest request) implements LedgerCommand {

        @Override
        public void addTo(Batch batch) {
            batch.record(request);
        }
    }

    /** Moves no money, and can close a missing pay or send, which is then refused for good, also when it still arrives. */
    record Confirm(LedgerRequest request, boolean closeIfMissing) implements LedgerCommand {

        @Override
        public void addTo(Batch batch) {
            batch.confirm(request, closeIfMissing);
        }
    }
}
