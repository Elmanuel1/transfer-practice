package com.example.transfers.models.transfer;

/** What a transfer asks the ledger to do with the money. */
public enum LedgerRequest {
    PAY,
    SEND,
    DELIVER,
    RETURN
}
