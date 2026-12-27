package com.example.bankproxy.models.payment;

import java.time.Instant;

/**
 * A payment that no other instance calls the bank for until the claim runs out. Every claim of a payment has another end, so an
 * answer that comes after the next claim is recognised as old.
 */
public record ClaimedPayment<P extends Payment.Open>(P payment, Instant claimedAt, Instant claimedUntil) {

    public PaymentId id() {
        return payment.order().id();
    }

    /**
     * What was saved during the call says already what the bank is asked next. Then only "paid" and "not paid" still count: after
     * an answer to a cancellation request, a payment is cancelled only by a status that was asked for later.
     */
    public Decision decide(Payment.Open locked, StatusCheck check, Instant now, RetryPolicy policy) {
        // The bank reported a payment that we never sent. The check was asked before that, so it proves nothing about it.
        if (locked.status() != payment.status()) {
            return new Decision.AskAgain(locked);
        }
        Decision decision = locked.decide(check, now, policy);
        boolean stillCounts = decision instanceof Decision.End && !(decision.payment() instanceof Payment.Cancelled);
        return stillCounts || locked.nextCall().equals(payment.nextCall()) ? decision : new Decision.AskAgain(locked);
    }
}
