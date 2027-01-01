package com.example.bankproxy.models.payment;

import java.time.Instant;

/**
 * A send that is saved, and not made yet.
 *
 * @param dueSince for a repeat, when the bank said that it does not have the payment
 */
public record ClaimedSend(ClaimedPayment<Payment.InProgress> claimed, Instant dueSince) {

    // The next check knows only when the payment was sent again. So a limit that passed before that, while the repeat waited, is told now.
    /** Returns what the log tells once this is saved. */
    public SavedDecision saved(RetryPolicy policy) {
        Payment.InProgress payment = claimed.payment();
        boolean isOverdue = policy.isOverdue(claimed.claimedAt(), payment.openSince(), dueSince);
        return new SavedDecision(claimed.id(), new Decision.KeepOpen(payment), isOverdue ? payment.openSince() : null);
    }
}
