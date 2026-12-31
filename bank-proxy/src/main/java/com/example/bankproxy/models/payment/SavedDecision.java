package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Tells the log which decision is saved.
 *
 * @param overdueSince since when the payment had no result, when it passed a limit just now
 */
public record SavedDecision(PaymentId paymentId, Decision decision, @Nullable Instant overdueSince) {

    public SavedDecision(PaymentId paymentId, Decision decision) {
        this(paymentId, decision, null);
    }
}
