package com.example.bankproxy.models.payment;

/** What happened to a payment at the bank. The last four are final. */
public enum PaymentStatus {
    /** No send was saved, so the bank does not have it. */
    PENDING,
    /** A send was saved, so the bank may have it. */
    IN_PROGRESS,
    PAID,
    FAILED,
    /** Means FAILED in the rows of an older version. */
    NOT_PAID,
    CANCELLED
}
