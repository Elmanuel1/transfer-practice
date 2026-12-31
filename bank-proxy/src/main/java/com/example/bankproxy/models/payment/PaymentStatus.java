package com.example.bankproxy.models.payment;

/** What happened to a payment at the bank. The last four are final. */
public enum PaymentStatus {
    /** No send was saved, so the bank does not have it. */
    PENDING,
    /** A send was saved, so the bank may have it. */
    IN_PROGRESS,
    PAID,
    FAILED,
    /** Means the same as FAILED. Only rows of an older version have it, and nothing writes it. */
    NOT_PAID,
    CANCELLED
}
