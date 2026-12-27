package com.example.bankproxy.models.payment;

import org.jspecify.annotations.Nullable;

/** A payment that the bank should make. One record per state, and a state will have only the moves that are legal from it. */
public sealed interface Payment {

    PaymentOrder order();

    PaymentStatus status();

    record Pending(PaymentOrder order) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.PENDING;
        }
    }

    record InProgress(PaymentOrder order) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.IN_PROGRESS;
        }
    }

    record Paid(PaymentOrder order) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.PAID;
        }
    }

    /** The reason is an ISO 20022 code, when the bank gave one. */
    record NotPaid(PaymentOrder order, @Nullable String reasonCode) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.NOT_PAID;
        }
    }

    record Cancelled(PaymentOrder order, CancelledBy cancelledBy) implements Payment {

        @Override
        public PaymentStatus status() {
            return PaymentStatus.CANCELLED;
        }
    }
}
