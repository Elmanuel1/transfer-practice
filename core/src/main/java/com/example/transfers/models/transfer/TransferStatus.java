package com.example.transfers.models.transfer;

/**
 * PENDING until the ledger says that it took the money. Then it is IN_PROGRESS while a bank sends the money, or COMPLETED
 * when it stays with us. With a later payment date it is SCHEDULED first, and CANCELLED when the exchange rate fell too far
 * by then.
 */
public enum TransferStatus {
    SCHEDULED,
    CANCELLED,
    PENDING,
    IN_PROGRESS,
    SETTLED,
    REJECTED,
    RETURNED,
    COMPLETED
}
