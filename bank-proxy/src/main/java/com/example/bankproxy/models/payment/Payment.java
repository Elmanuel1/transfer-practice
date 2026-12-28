package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A payment that the bank should make. One record per state, and a state has only the moves that are legal from it. */
public sealed interface Payment {

    PaymentOrder order();

    PaymentStatus status();

    /** Null when nobody asked for one. */
    @Nullable CancellationRequest cancellation();

    /** As it is once somebody asks to cancel it. One that was sent is cancelled only for a customer, and a result stays. */
    Payment requestCancellation(CancelledBy requestedBy, Instant now, RetryPolicy policy);

    /** What the bank says, when a final result says something else. Null when they agree, or the bank named no result. */
    default @Nullable String contradiction(@Nullable ResultCode said) {
        return said != null && this instanceof Final && (this instanceof Paid) != (said == ResultCode.ACSC) ? said.name() : null;
    }

    record Pending(PaymentOrder order) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.PENDING;
        }

        @Override
        public @Nullable CancellationRequest cancellation() {
            return null;
        }

        public InProgress toInProgress(Instant now, RetryPolicy policy) {
            return InProgress.sent(order, new SendCount(1, now, now), null, policy);
        }

        @Override
        public StoppedPayment requestCancellation(CancelledBy requestedBy, Instant now, RetryPolicy policy) {
            return new StoppedPayment(order, CancellationRequest.unsent(requestedBy, now), NextCall.findStatus(now));
        }
    }

    /** The bank is asked about it, so there is always a time for the next call. */
    sealed interface Open extends Payment permits InProgress, StoppedPayment {

        NextCall nextCall();

        Decision decide(StatusCheck check, Instant now, RetryPolicy policy);

        /** When the time began after which a person is told. */
        Instant openSince();

        boolean isOverdue(Instant now, RetryPolicy policy);
    }

    /** The bank may have it. So the only way on is to ask. */
    record InProgress(PaymentOrder order, SendCount count, @Nullable CancellationRequest cancellation, NextCall nextCall)
            implements Open {

        private static InProgress sent(
                PaymentOrder order, SendCount count, @Nullable CancellationRequest cancellation, RetryPolicy policy) {
            return new InProgress(order, count, cancellation, NextCall.findStatus(policy.notFoundCountsFrom(count)));
        }

        static InProgress withRequest(PaymentOrder order, SendCount count, CancellationRequest request, Instant now) {
            NextCall next = request.isOpen() ? NextCall.requestCancellation(now) : NextCall.findStatus(now);
            return new InProgress(order, count, request, next);
        }

        @Override
        public PaymentStatus status() {
            return PaymentStatus.IN_PROGRESS;
        }

        @Override
        public InProgress requestCancellation(CancelledBy requestedBy, Instant now, RetryPolicy policy) {
            if (requestedBy != CancelledBy.CUSTOMER) {
                return this;
            }
            return cancellation == null
                    ? withRequest(order, count, CancellationRequest.toBank(requestedBy, now, policy), now)
                    : new InProgress(order, count, cancellation.byCustomer(), nextCall);
        }

        public Paid paid(Instant now) {
            return new Paid(order, rejected(now));
        }

        /** "Failed" gives no money back yet: the bank is asked for the status at once. */
        public Decision decide(SendReply reply, Instant now) {
            return switch (reply) {
                case SendReply.Paid _ -> new Decision.End(paid(now));
                case SendReply.Failed _ when nextCall.kind() == NextCall.Kind.FIND_STATUS -> new Decision.AskAgain(with(NextCall.findStatus(now)));
                case SendReply.InProgress _ when cancellation != null && cancellation.neverArrived() -> arrived(cancellation, now);
                case SendReply.Failed _,
                        SendReply.InProgress _,
                        SendReply.UnknownCode _,
                        SendReply.NoAnswer _ -> new Decision.AskAgain(this);
            };
        }

        /** The status decides about the money, so the bank is asked for it at once. */
        public Decision decide(CancellationReply reply, Instant now) {
            if (cancellation == null || !(reply instanceof CancellationReply.Answered(CancellationAnswer answer))) {
                return new Decision.AskAgain(with(NextCall.findStatus(now)));
            }
            return new Decision.AskAgain(
                    new InProgress(order, count, cancellation.answered(answer, now), NextCall.findStatus(now)));
        }

        @Override
        public Decision decide(StatusCheck check, Instant now, RetryPolicy policy) {
            return switch (check) {
                case StatusCheck.Paid _ -> new Decision.End(paid(now));
                case StatusCheck.Failed failed when cancellation != null && cancellation.endsWhenFailed(failed.reasonCode()) ->
                    cancelled(cancellation, now);
                case StatusCheck.Failed failed -> new Decision.End(new NotPaid(order, failed.reasonCode(), rejected(now)));
                case StatusCheck.NotFound _ when cancellation != null && cancellation.endsWhenNotFound() -> cancelled(cancellation, now);
                case StatusCheck.NotFound _ when cancellation != null && cancellation.isOpen() -> askAgain(now, policy);
                case StatusCheck.NotFound _ when count.sends() < policy.maxSends() ->
                    new Decision.SendAgain(sent(order, count.next(now), cancellation, policy));
                case StatusCheck.NotFound _ when cancellation == null && policy.takesCancellationRequests() ->
                    new Decision.AskAgain(withRequest(order, count, CancellationRequest.toBank(CancelledBy.NOT_FOUND, now, policy), now));
                case StatusCheck.NotFound _ ->
                    new Decision.CallPerson(
                            with(policy.after(now, count, cancellation)),
                            "is not at the bank after the last send, and cannot be cancelled there");
                case StatusCheck.AtBank _ when cancellation != null && cancellation.neverArrived() -> arrived(cancellation, now);
                case StatusCheck.AtBank _, StatusCheck.Undecided _ -> askAgain(now, policy);
            };
        }

        private Decision arrived(CancellationRequest request, Instant now) {
            return new Decision.AskAgain(withRequest(order, count, request.arrived(now), now));
        }

        private Decision askAgain(Instant now, RetryPolicy policy) {
            return new Decision.AskAgain(with(policy.after(now, count, cancellation)));
        }

        private InProgress with(NextCall next) {
            return new InProgress(order, count, cancellation, next);
        }

        private Decision cancelled(CancellationRequest request, Instant now) {
            return new Decision.End(new Cancelled(order, request.requestedBy(), request.accept(now)));
        }

        @Override
        public Instant openSince() {
            return count.firstAt();
        }

        private @Nullable CancellationRequest rejected(Instant now) {
            return cancellation == null ? null : cancellation.reject(now);
        }

        @Override
        public boolean isOverdue(Instant now, RetryPolicy policy) {
            return policy.isOverdue(now, openSince(), policy.lastAnswer(nextCall, count, cancellation));
        }
    }

    /** The first one that is saved stays, whatever the bank says later. */
    sealed interface Final extends Payment {

        @Override
        default Payment requestCancellation(CancelledBy requestedBy, Instant now, RetryPolicy policy) {
            return this;
        }
    }

    record Paid(PaymentOrder order, @Nullable CancellationRequest cancellation) implements Final {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.PAID;
        }
    }

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record NotPaid(PaymentOrder order, @Nullable String reasonCode, @Nullable CancellationRequest cancellation)
            implements Final {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.NOT_PAID;
        }
    }

    record Cancelled(PaymentOrder order, CancelledBy cancelledBy, @Nullable CancellationRequest cancellation)
            implements Final {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.CANCELLED;
        }
    }
}
