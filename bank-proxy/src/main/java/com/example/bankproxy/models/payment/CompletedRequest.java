package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A request to the bank whose call is over, for a payment that was claimed for it, with the reply. */
public sealed interface CompletedRequest {

    ClaimedPayment<?> claimed();

    /** Returns the code of the bank when it cannot be true together with what is saved. */
    @Nullable String contradiction(Payment saved);

    Decision.PaymentUpdate decide(Payment.Open saved, Instant now, RetryPolicy policy);

    record CreditTransfer(ClaimedPayment<Payment.InProgress> claimed, SendReply reply) implements CompletedRequest {

        @Override
        public @Nullable String contradiction(Payment saved) {
            return saved.contradiction(reply.result());
        }

        @Override
        public Decision.PaymentUpdate decide(Payment.Open saved, Instant now, RetryPolicy policy) {
            return inProgress(saved).decide(reply, now);
        }
    }

    record StatusRequest(ClaimedPayment<Payment.Open> claimed, StatusReply reply) implements CompletedRequest {

        @Override
        public @Nullable String contradiction(Payment saved) {
            return saved.contradiction(reply.result());
        }

        @Override
        public Decision.PaymentUpdate decide(Payment.Open saved, Instant now, RetryPolicy policy) {
            return claimed.decide(saved, StatusCheck.of(claimed, reply, policy), now, policy);
        }
    }

    record Cancellation(ClaimedPayment<Payment.Open> claimed, CancellationMessage message, CancellationReply reply)
            implements CompletedRequest {

        @Override
        public @Nullable String contradiction(Payment saved) {
            return reply.contradiction(saved.cancellation(), message);
        }

        @Override
        public Decision.PaymentUpdate decide(Payment.Open saved, Instant now, RetryPolicy policy) {
            return claimed.decide(inProgress(saved), reply, now);
        }
    }

    // Only one in progress is sent or cancelled at the bank, and as long as the claim is ours it stays that.
    private static Payment.InProgress inProgress(Payment.Open payment) {
        return (Payment.InProgress) payment;
    }
}
