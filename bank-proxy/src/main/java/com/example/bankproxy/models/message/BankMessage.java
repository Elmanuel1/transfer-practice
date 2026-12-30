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
    public Reaction decide(Payment payment, Instant now, RetryPolicy policy) {
        return reference.matches(payment.order(), null)
                ? content.decide(payment, reference, now, policy)
                : new Reaction.CallPerson("has another amount in a message of the bank");
    }

    public sealed interface Content {

        Reaction decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy);
    }

    /** It counts as much as the reply to a send: "paid" is final, and after "failed" the bank is asked for the status. */
    public record StatusReport(SendReply reply) implements Content {

        @Override
        public Reaction decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy) {
            return switch (payment) {
                case Payment.InProgress inProgress -> Reaction.of(inProgress, inProgress.decide(reply, now));
                case Payment.Final result when result.contradiction(reply.result()) != null ->
                    new Reaction.CallPerson("is %s, and the bank reports %s".formatted(result.status(), reply.result()));
                case Payment.Final _ -> new Reaction.Nothing();
                case Payment.Pending pending -> new Reaction.Follow(found(pending, now, policy));
                case StoppedPayment stopped -> new Reaction.Follow(stopped.atBank(now, policy));
            };
        }
    }

    public record CancellationReport(CancellationReply reply) implements Content {

        @Override
        public Reaction decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy) {
            CancellationRequest request = payment.cancellation();
            CancellationMessage message = request == null ? null : request.state().message();
            if (request == null || message == null) {
                return new Reaction.CallPerson("has no cancellation request at the bank, and the bank answers one");
            }
            if (!reference.refersTo(message) || !(reply instanceof CancellationReply.Received(BankCancellationStatus bankStatus))) {
                return new Reaction.Nothing();
            }
            if (reply.contradiction(request, message) != null) {
                return new Reaction.CallPerson("got a second answer to its cancellation request, %s".formatted(bankStatus.code()));
            }
            return payment instanceof Payment.InProgress inProgress
                    ? Reaction.of(inProgress, inProgress.decide(reply, now))
                    : new Reaction.Nothing();
        }
    }

    /** The bank sends the money back. The reason is an ISO 20022 code, when the bank gave one. */
    public record ReturnReport(@Nullable String reasonCode) implements Content {

        @Override
        public Reaction decide(Payment payment, OriginalTransactionReference reference, Instant now, RetryPolicy policy) {
            return switch (payment) {
                case Payment.Paid _ -> new Reaction.Return(List.of(), reasonCode);
                case Payment.InProgress inProgress -> new Reaction.Return(List.of(new Decision.End(inProgress.paid(now))), reasonCode);
                case Payment.Final result ->
                    new Reaction.CallPerson("is %s, and the bank sends its money back".formatted(result.status()));
                case Payment.Pending pending -> returned(found(pending, now, policy), now);
                case StoppedPayment stopped -> returned(stopped.atBank(now, policy), now);
            };
        }

        private Reaction returned(Decision.CallPerson found, Instant now) {
            return new Reaction.Return(List.of(found, new Decision.End(found.payment().paid(now))), reasonCode);
        }
    }

    /** The bank has it, and we did not send it yet. */
    private static Decision.CallPerson found(Payment.Pending pending, Instant now, RetryPolicy policy) {
        return pending.requestCancellation(CancelledBy.TIME_LIMIT, now, policy).atBank(now, policy);
    }
}
