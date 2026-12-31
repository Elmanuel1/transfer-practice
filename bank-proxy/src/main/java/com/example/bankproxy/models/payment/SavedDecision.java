package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * A decision that is saved, for the log.
 *
 * @param overdueSince since when the payment had no result, when it passed a limit just now
 */
public record SavedDecision(PaymentId paymentId, Decision decision, @Nullable Instant overdueSince) {

    public SavedDecision(PaymentId paymentId, Decision decision) {
        this(paymentId, decision, null);
    }
}
