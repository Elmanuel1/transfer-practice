package com.example.bankproxy.models.payment;

import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A payment that no other instance calls the bank for until the claim runs out. Every claim of a payment has another end, so an
 * answer that comes after the next claim is recognised as old.
 */
public record ClaimedPayment<P extends Payment.Open>(P payment, Instant claimedAt, Instant claimedUntil) {

    public PaymentId id() {
        return payment.order().id();
    }

    /** The reply is about the request that went out. A second request can be saved during the call, and still has to go out. */
    public Decision.PaymentUpdate decide(Payment.InProgress locked, CancellationReply reply, Instant now) {
        return Objects.equals(sentRequest(locked), sentRequest(payment)) ? locked.decide(reply, now) : new Decision.KeepOpen(locked);
    }

    private static @Nullable CancellationMessage sentRequest(Payment.Open payment) {
        CancellationRequest request = payment.cancellation();
        return request == null ? null : request.state().message();
    }

    /**
     * What was saved during the call says already what the bank is asked next. Then only "paid" and "not paid" still count: after
     * an answer to a cancellation request, a payment is cancelled only by a status that was asked for later.
     */
    public Decision.PaymentUpdate decide(Payment.Open locked, StatusCheck check, Instant now, RetryPolicy policy) {
        // The bank reported a payment that we never sent. The check was asked before that, so it proves nothing about it.
        if (locked.status() != payment.status()) {
            return new Decision.KeepOpen(locked);
        }
        Decision.PaymentUpdate decision = locked.decide(check, now, policy);
        boolean stillCounts = decision instanceof Decision.RecordResult && !(decision.payment() instanceof Payment.Cancelled);
        return stillCounts || locked.nextCall().equals(payment.nextCall()) ? decision : new Decision.KeepOpen(locked);
    }
}
