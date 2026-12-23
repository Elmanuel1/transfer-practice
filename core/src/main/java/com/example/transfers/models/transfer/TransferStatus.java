package com.example.transfers.models.transfer;

/**
 * PENDING while a bank sends the money, and COMPLETED when it stays with us. With a later payment date it is SCHEDULED
 * first, and CANCELLED when the exchange rate fell too far by then.
 */
public enum TransferStatus {
    SCHEDULED,
    CANCELLED,
    PENDING,
    SETTLED,
    REJECTED,
    RETURNED,
    COMPLETED
}
