package com.example.bankproxy.models.message;

import com.example.bankproxy.models.payment.AnswerReference;
import com.example.bankproxy.models.payment.CancellationAnswer;
import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.CancellationReply;
import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.SendReply;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What a bank reports without being asked.
 *
 * @param id the same when the bank repeats the message
 * @param code what the message says, as the bank wrote it
 */
public record BankMessage(String id, PaymentId paymentId, String code, AnswerReference reference, Content content) {

    /** What the message changes. One that comes too late or about something else changes nothing. */
    public Reaction decide(Payment payment, Instant now) {
        return reference.fits(payment.order(), null)
                ? content.decide(payment, reference, now)
                : new Reaction.CallPerson("has another amount in a message of the bank");
    }

    public sealed interface Content {

        Reaction decide(Payment payment, AnswerReference reference, Instant now);
    }

    /** It counts as much as the reply to a send: "paid" is final, and after "failed" the bank is asked for the status. */
    public record StatusReport(SendReply reply) implements Content {

        @Override
        public Reaction decide(Payment payment, AnswerReference reference, Instant now) {
            return switch (payment) {
                case Payment.InProgress inProgress -> Reaction.of(inProgress, inProgress.decide(reply, now));
                case Payment.Final result when result.disagreesWith(reply.result()) ->
                    new Reaction.CallPerson("is %s, and the bank reports %s".formatted(result.status(), reply.result()));
                case Payment.Final _ -> new Reaction.Nothing();
                case Payment.Pending _, Payment.Open _ -> new Reaction.CallPerson("was never sent, and the bank reports about it");
            };
        }
    }

    public record CancellationReport(CancellationReply reply) implements Content {

        @Override
        public Reaction decide(Payment payment, AnswerReference reference, Instant now) {
            CancellationRequest request = payment.cancellation();
            CancellationMessage message = request == null ? null : request.state().message();
            if (request == null || message == null) {
                return new Reaction.CallPerson("has no cancellation request at the bank, and the bank answers one");
            }
            if (!reference.names(message) || !(reply instanceof CancellationReply.Answered(CancellationAnswer answer))) {
                return new Reaction.Nothing();
            }
            if (request.contradicts(answer)) {
                return new Reaction.CallPerson("got a second answer to its cancellation request, %s".formatted(answer.code()));
            }
            return payment instanceof Payment.InProgress inProgress
                    ? Reaction.of(inProgress, inProgress.decide(reply, now))
                    : new Reaction.Nothing();
        }
    }

    /** The bank sends the money back. The reason is an ISO 20022 code, when the bank gave one. */
    public record ReturnReport(@Nullable String reasonCode) implements Content {

        @Override
        public Reaction decide(Payment payment, AnswerReference reference, Instant now) {
            return switch (payment) {
                case Payment.Paid paid -> new Reaction.Return(paid, reasonCode);
                case Payment.InProgress inProgress -> new Reaction.Return(inProgress.paid(now), reasonCode);
                case Payment.Final result ->
                    new Reaction.CallPerson("is %s, and the bank sends its money back".formatted(result.status()));
                case Payment.Pending _, Payment.Open _ ->
                    new Reaction.CallPerson("was never sent, and the bank sends its money back");
            };
        }
    }
}
