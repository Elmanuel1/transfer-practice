package com.example.bankproxy.models.payment;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** How far a cancellation request is. While it is open, the payment is not sent. */
public sealed interface CancellationState {

    CancellationStatus status();

    /** The last one that was saved to go to the bank, or null when the bank only gets asked for the status. */
    @Nullable CancellationMessage message();

    @Nullable BankCancellationStatus bankStatus();

    static CancellationState pending(@Nullable CancellationMessage message, @Nullable BankCancellationStatus bankStatus) {
        if (message == null) {
            return new Unsent();
        }
        if (bankStatus == null) {
            return new Sent(message);
        }
        return bankStatus.neverHadThePayment() ? new NeverArrived(message, bankStatus) : new Undecided(message, bankStatus);
    }

    /** For a payment that was never sent. */
    record Unsent() implements CancellationState {

        @Override
        public CancellationStatus status() {
            return CancellationStatus.PENDING;
        }

        @Override
        public @Nullable CancellationMessage message() {
            return null;
        }

        @Override
        public @Nullable BankCancellationStatus bankStatus() {
            return null;
        }
    }

    /** Saved to go to the bank, and without an answer. */
    record Sent(CancellationMessage message) implements CancellationState {

        @Override
        public CancellationStatus status() {
            return CancellationStatus.PENDING;
        }

        @Override
        public @Nullable BankCancellationStatus bankStatus() {
            return null;
        }
    }

    /** The bank has the request, and has not decided. */
    record Undecided(CancellationMessage message, BankCancellationStatus bankStatus) implements CancellationState {

        @Override
        public CancellationStatus status() {
            return CancellationStatus.PENDING;
        }
    }

    /** The bank says that it never had the payment. It can still arrive. */
    record NeverArrived(CancellationMessage message, BankCancellationStatus bankStatus) implements CancellationState {

        @Override
        public CancellationStatus status() {
            return CancellationStatus.PENDING;
        }
    }

    record Accepted(
            @Nullable CancellationMessage message, @Nullable BankCancellationStatus bankStatus, Instant decidedAt)
            implements CancellationState {

        @Override
        public CancellationStatus status() {
            return CancellationStatus.ACCEPTED;
        }
    }

    record Rejected(
            @Nullable CancellationMessage message, @Nullable BankCancellationStatus bankStatus, Instant decidedAt)
            implements CancellationState {

        @Override
        public CancellationStatus status() {
            return CancellationStatus.REJECTED;
        }
    }
}
