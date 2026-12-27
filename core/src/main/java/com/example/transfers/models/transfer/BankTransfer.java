package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventNotApplicableException;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import lombok.With;
import org.jspecify.annotations.Nullable;

/**
 * A transfer to someone outside, sent through a bank. One record per state. A state has only the moves that are legal
 * from it, so an illegal move does not compile.
 */
public sealed interface BankTransfer extends Transfer {

    record InProgress(String id, Quote quote, Price price, @With @Nullable Cancellation cancellation)
            implements BankTransfer, HeldTransfer, UnsettledTransfer, ReturnableTransfer {

        InProgress(String id, Quote quote, Price price) {
            this(id, quote, price, null);
        }

        @Override
        public TransferStatus status() {
            return TransferStatus.IN_PROGRESS;
        }

        /** The bank has it, and nothing here can stop it. */
        @Override
        public InProgress cancel(Instant now) {
            return withCancellation(Cancellation.REJECTED);
        }

        Settled settle() {
            return new Settled(id, quote, price, cancellation);
        }

        /** The money is back. When that is what the customer asked for, nothing failed. */
        Transfer giveBack(@Nullable String reasonCode) {
            return cancellation == Cancellation.REQUESTED
                    ? new CancelledTransfer(id, quote, cancellation)
                    : new Rejected(id, quote, price, reasonCode, cancellation);
        }

        ReturnedEarly returnEarly(@Nullable String reasonCode) {
            return new ReturnedEarly(id, quote, price, reasonCode, cancellation);
        }
    }

    /**
     * The bank reported the return before the settlement. The return proves that the bank settled the transfer, so
     * settling is the only move left.
     */
    record ReturnedEarly(
            String id, Quote quote, Price price, @Nullable String reasonCode, @With @Nullable Cancellation cancellation)
            implements BankTransfer, UnsettledTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.IN_PROGRESS;
        }

        /** The bank paid already. */
        @Override
        public ReturnedEarly cancel(Instant now) {
            return withCancellation(Cancellation.REJECTED);
        }

        /** The ledger gives the money to the bank first. Then it waits to go back to the sender. */
        WaitingTransfer.Return settleFirst(Instant now) {
            return new WaitingTransfer.Return(new Settled(id, quote, price, cancellation), reasonCode, now);
        }
    }

    record Settled(String id, Quote quote, Price price, @Nullable Cancellation cancellation)
            implements BankTransfer, ReturnableTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.SETTLED;
        }

        Returned giveBack(@Nullable String reasonCode) {
            return new Returned(id, quote, price, reasonCode, cancellation);
        }
    }

    record Rejected(
            String id, Quote quote, Price price, @Nullable String reasonCode, @Nullable Cancellation cancellation)
            implements BankTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.REJECTED;
        }
    }

    record Returned(
            String id, Quote quote, Price price, @Nullable String reasonCode, @Nullable Cancellation cancellation)
            implements BankTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.RETURNED;
        }
    }

    @Override
    default boolean returnReceived() {
        return this instanceof ReturnedEarly || this instanceof Returned;
    }

    /** The state and the event are known only when the request arrives, so this decides at run time. */
    @Override
    default Transfer apply(BankEventType event, @Nullable String reasonCode, Instant now) {
        return switch (this) {
            case InProgress inProgress ->
                switch (event) {
                    case SETTLED -> new WaitingTransfer.Deliver(inProgress, now);
                    case REJECTED -> new WaitingTransfer.Return(inProgress, reasonCode, now);
                    case RETURNED -> inProgress.returnEarly(reasonCode);
                };
            case ReturnedEarly returnedEarly ->
                switch (event) {
                    case SETTLED -> new WaitingTransfer.Deliver(returnedEarly, now);
                    case REJECTED, RETURNED -> throw notApplicable(status() + " with a return received", event);
                };
            case Settled settled ->
                switch (event) {
                    case RETURNED -> new WaitingTransfer.Return(settled, reasonCode, now);
                    case SETTLED, REJECTED -> throw notApplicable(status().name(), event);
                };
            case Rejected rejected -> throw notApplicable(rejected.status().name(), event);
            case Returned returned -> throw notApplicable(returned.status().name(), event);
        };
    }

    private BankEventNotApplicableException notApplicable(String state, BankEventType event) {
        return new BankEventNotApplicableException(id(), state, event.name());
    }
}
