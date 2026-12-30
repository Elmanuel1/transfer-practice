package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** What the bank said in a call about a payment that was claimed for it. */
public sealed interface BankAnswer {

    ClaimedPayment<?> claimed();

    /** Returns what the bank said when it cannot be true together with what is saved. */
    @Nullable String contradiction(Payment saved);

    Decision decide(Payment.Open saved, Instant now, RetryPolicy policy);

    record ToSend(ClaimedPayment<Payment.InProgress> claimed, SendReply reply) implements BankAnswer {

        @Override
        public @Nullable String contradiction(Payment saved) {
            return saved.contradiction(reply.result());
        }

        @Override
        public Decision decide(Payment.Open saved, Instant now, RetryPolicy policy) {
            return inProgress(saved).decide(reply, now);
        }
    }

    record ToStatusRequest(ClaimedPayment<Payment.Open> claimed, StatusReply reply) implements BankAnswer {

        @Override
        public @Nullable String contradiction(Payment saved) {
            return saved.contradiction(reply.result());
        }

        @Override
        public Decision decide(Payment.Open saved, Instant now, RetryPolicy policy) {
            return claimed.decide(saved, StatusCheck.of(claimed, reply, policy), now, policy);
        }
    }

    record ToCancellationRequest(ClaimedPayment<Payment.Open> claimed, CancellationMessage message, CancellationReply reply)
            implements BankAnswer {

        @Override
        public @Nullable String contradiction(Payment saved) {
            return reply.contradiction(saved.cancellation(), message);
        }

        @Override
        public Decision decide(Payment.Open saved, Instant now, RetryPolicy policy) {
            return claimed.decide(inProgress(saved), reply, now);
        }
    }

    // Only one in progress is sent or cancelled at the bank, and as long as the claim is ours it stays that.
    private static Payment.InProgress inProgress(Payment.Open payment) {
        return (Payment.InProgress) payment;
    }
}
