package com.example.bankproxy.models.message;

import com.example.bankproxy.models.payment.BankCancellationStatus;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.CancelledBy;
import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.OriginalTransactionReference;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.models.payment.SendReply;
import com.example.bankproxy.models.payment.StoppedPayment;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What a bank reports without being asked.
 *
 * @param id the same when the bank repeats the message
 * @param code what the message says, as the bank wrote it
 */
public record BankMessage(String id, PaymentId paymentId, String code, OriginalTransactionReference reference, Content content) {

    /** What the message changes. One that comes too late or about something else changes nothing. */
    public Decision decide(Payment payment, Instant now, RetryPolicy policy) {
        return reference.matches(payment.order(), null)
                ? content.decide(payment, reference, now, policy)
                : new Decision.ManualReview("has another amount in a message of the bank");
    }

    public sealed interface Content {

        Decision decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy);
    }

    /** It counts as much as the reply to a send: "paid" is final, and after "failed" the bank is asked for the status. */
    public record StatusReport(SendReply reply) implements Content {

        @Override
        public Decision decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy) {
            return switch (payment) {
                case Payment.InProgress inProgress -> changeOf(inProgress, inProgress.decide(reply, now));
                case Payment.Final result when result.contradiction(reply.result()) != null ->
                    new Decision.ManualReview("is %s, and the bank reports %s".formatted(result.status(), reply.result()));
                case Payment.Final _ -> new Decision.NoChange();
                case Payment.Pending pending -> Decision.KeepOpen.neverSent(found(pending, now, policy));
                case StoppedPayment stopped -> Decision.KeepOpen.neverSent(stopped.foundAtBank(now, policy));
            };
        }
    }

    public record CancellationReport(CancellationReply reply) implements Content {

        @Override
        public Decision decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy) {
            CancellationRequest request = payment.cancellation();
            CancellationMessage message = request == null ? null : request.state().message();
            if (request == null || message == null) {
                return new Decision.ManualReview("has no cancellation request at the bank, and the bank answers one");
            }
            if (!reference.refersTo(message) || !(reply instanceof CancellationReply.Received(BankCancellationStatus bankStatus))) {
                return new Decision.NoChange();
            }
            if (reply.contradiction(request, message) != null) {
                return new Decision.ManualReview("got a second answer to its cancellation request, %s".formatted(bankStatus.code()));
            }
            return payment instanceof Payment.InProgress inProgress
                    ? changeOf(inProgress, inProgress.decide(reply, now))
                    : new Decision.NoChange();
        }
    }

    /** The bank sends the money back. The reason is an ISO 20022 code, when the bank gave one. */
    public record ReturnReport(@Nullable String reasonCode) implements Content {

        @Override
        public Decision decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy) {
            return switch (payment) {
                case Payment.Paid _ -> new Decision.RecordReturnedMoney(List.of(), reasonCode);
                case Payment.InProgress inProgress ->
                    new Decision.RecordReturnedMoney(List.of(new Decision.RecordResult(inProgress.paid(now))), reasonCode);
                case Payment.Final result ->
                    new Decision.ManualReview("is %s, and the bank sends its money back".formatted(result.status()));
                case Payment.Pending pending -> returned(found(pending, now, policy), now);
                case StoppedPayment stopped -> returned(stopped.foundAtBank(now, policy), now);
            };
        }

        private Decision returned(Payment.InProgress found, Instant now) {
            return new Decision.RecordReturnedMoney(
                    List.of(Decision.KeepOpen.neverSent(found), new Decision.RecordResult(found.paid(now))), reasonCode);
        }
    }

    /** The bank has it, and we did not send it yet. */
    private static Payment.InProgress found(Payment.Pending pending, Instant now, RetryPolicy policy) {
        return pending.requestCancellation(CancelledBy.TIME_LIMIT, now, policy).foundAtBank(now, policy);
    }

    private static Decision changeOf(Payment before, Decision.PaymentUpdate update) {
        return update.payment().equals(before) ? new Decision.NoChange() : update;
    }
}
