package com.example.bankproxy.models.payment;

/** Where a cancellation came from. */
public enum CancelledBy {
    CUSTOMER,
    /** It was not sent in time. */
    TIME_LIMIT,
    BANK_UNAVAILABLE,
    /** The bank did not have it after the last send. */
    NOT_FOUND
}
