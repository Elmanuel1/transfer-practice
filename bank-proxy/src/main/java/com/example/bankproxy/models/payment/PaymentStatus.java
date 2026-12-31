package com.example.bankproxy.models.payment;

/** What happened to a payment at the bank. The last four are final. */
public enum PaymentStatus {
    /** No send was saved, so the bank does not have it. */
    PENDING,
    /** A send was saved, so the bank may have it. */
    IN_PROGRESS,
    PAID,
    NOT_PAID,
    /** Means the same as NOT_PAID. Both are read, and only NOT_PAID is written. */
    FAILED,
    CANCELLED
}
