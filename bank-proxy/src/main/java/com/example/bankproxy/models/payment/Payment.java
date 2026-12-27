package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A payment that the bank should make. One record per state, and a state has only the moves that are legal from it. */
public sealed interface Payment {

    PaymentOrder order();

    PaymentStatus status();

    record Pending(PaymentOrder order) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.PENDING;
        }

        public InProgress send(Instant now, RetryPolicy policy) {
            SendCount first = new SendCount(1, now, now);
            return new InProgress(order, first, policy.trustedFrom(first));
        }
    }

    /** The bank may have it. So the only way on is to ask, and there is always a time for the next question. */
    record InProgress(PaymentOrder order, SendCount count, Instant nextCheckAt) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.IN_PROGRESS;
        }

        /** "Failed" gives no money back yet: the bank is asked for the status at once. */
        public Decision decide(SendReply reply, Instant now) {
            return switch (reply) {
                case SendReply.Paid _ -> new Decision.End(new Paid(order));
                case SendReply.Failed _ -> new Decision.AskAgain(new InProgress(order, count, now));
                case SendReply.InProgress _, SendReply.UnknownCode _, SendReply.NoAnswer _ -> new Decision.AskAgain(this);
            };
        }

        public Decision decide(StatusCheck check, Instant now, RetryPolicy policy) {
            return switch (check) {
                case StatusCheck.Paid _ -> new Decision.End(new Paid(order));
                case StatusCheck.Failed failed -> new Decision.End(new NotPaid(order, failed.reasonCode()));
                case StatusCheck.NotFound _ when count.sends() < policy.maxSends() -> {
                    SendCount next = count.next(now);
                    yield new Decision.SendAgain(new InProgress(order, next, policy.trustedFrom(next)));
                }
                case StatusCheck.NotFound _, StatusCheck.Undecided _ -> {
                    Instant trustedFrom = policy.trustedFrom(count);
                    Instant nextCheck = trustedFrom.isAfter(now) ? trustedFrom : now.plus(policy.statusEvery());
                    yield new Decision.AskAgain(new InProgress(order, count, nextCheck));
                }
            };
        }

        /** True at the first check after a person has to be told. It can be true twice, and is never left out. */
        public boolean isOverdue(Instant now, RetryPolicy policy) {
            Instant lastCheck = nextCheckAt.minus(policy.statusEvery());
            return policy.overdueAfter().stream()
                    .map(count.firstAt()::plus)
                    .anyMatch(time -> time.isAfter(lastCheck) && !time.isAfter(now));
        }
    }

    /** The first one that is saved stays, whatever the bank says later. */
    sealed interface Final extends Payment {

        default boolean agreesWith(ResultCode code) {
            return (status() == PaymentStatus.PAID) == (code == ResultCode.ACSC);
        }
    }

    record Paid(PaymentOrder order) implements Final {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.PAID;
        }
    }

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record NotPaid(PaymentOrder order, @Nullable String reasonCode) implements Final {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.NOT_PAID;
        }
    }

    record Cancelled(PaymentOrder order, CancelledBy cancelledBy) implements Final {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.CANCELLED;
        }
    }
}
