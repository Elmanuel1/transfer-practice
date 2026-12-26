package com.example.transfers.models.transfer;

/** What a transfer asks the ledger to do with the money. */
public enum LedgerRequest {
    PAY,
    SEND,
    DELIVER,
    RETURN;

    /** The first request of a transfer takes the money from the sender. */
    public boolean isFirst() {
        return switch (this) {
            case PAY, SEND -> true;
            case DELIVER, RETURN -> false;
        };
    }
}
