package com.example.transfers.models.transfer;

/**
 * PENDING until the ledger says that it took the money, then IN_PROGRESS while a bank sends it, or COMPLETED when it stays with us.
 * With a later payment date it is SCHEDULED first, and CANCELLED when the exchange rate fell too far by then.
 * It is CANCELLED too when the customer asked for that in time.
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
