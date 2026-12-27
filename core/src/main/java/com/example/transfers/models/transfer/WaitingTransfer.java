package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventNotApplicableException;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Has asked the ledger to move the money, and has no answer yet. */
public sealed interface WaitingTransfer extends Transfer
        permits FirstRequest, WaitingTransfer.DeliverInside, WaitingTransfer.Deliver, WaitingTransfer.Return {

    LedgerRequest request();

    Instant since();

    /** The ledger did it. An early return waits for its next request from now on. */
    Transfer recorded(Instant now);

    /** The ledger did it, and we learn it after the time limit. The reason is for a payment that is given up because of that. */
    default Transfer recordedLate(String reasonCode, Instant now) {
        return recorded(now);
    }

    @Override
    default Transfer apply(BankEventType event, @Nullable String reasonCode, Instant now) {
        String received = returnReceived() ? " with a return received" : "";
        throw new BankEventNotApplicableException(id(), status() + received + " and waits for " + request(), event.name());
    }

    /** The payment date came, and the money stays with us. The price can be a new one of that day. */
    record DeliverInside(ScheduledTransfer held, Price price, Instant since) implements WaitingTransfer {

        @Override
        public LedgerRequest request() {
            return LedgerRequest.DELIVER;
        }

        @Override
        public String id() {
            return held.id();
        }

        @Override
        public Quote quote() {
            return held.quote();
        }

        @Override
        public TransferStatus status() {
            return held.status();
        }

        @Override
        public @Nullable Cancellation cancellation() {
            return held.cancellation();
        }

        /** Too late: the ledger is moving the money to the receiver. */
        @Override
        public Transfer cancel(Instant now) {
            return new DeliverInside(held.withCancellation(Cancellation.REJECTED), price, since);
        }

        @Override
        public CompletedTransfer recorded(Instant now) {
            return held.complete(price);
        }
    }

    /** A bank paid the receiver. */
    record Deliver(UnsettledTransfer sent, Instant since) implements WaitingTransfer {

        @Override
        public LedgerRequest request() {
            return LedgerRequest.DELIVER;
        }

        @Override
        public String id() {
            return sent.id();
        }

        @Override
        public Quote quote() {
            return sent.quote();
        }

        @Override
        public Price price() {
            return sent.price();
        }

        @Override
        public TransferStatus status() {
            return sent.status();
        }

        @Override
        public @Nullable Cancellation cancellation() {
            return sent.cancellation();
        }

        /** Too late: the bank paid the receiver. */
        @Override
        public Transfer cancel(Instant now) {
            return new Deliver(sent.withCancellation(Cancellation.REJECTED), since);
        }

        @Override
        public boolean returnReceived() {
            return sent.returnReceived();
        }

        /** A return can arrive before the ledger answers. It is kept, and follows. */
        @Override
        public Transfer apply(BankEventType event, @Nullable String reasonCode, Instant now) {
            if (event == BankEventType.RETURNED && sent instanceof BankTransfer.InProgress inProgress) {
                return new Deliver(inProgress.returnEarly(reasonCode), since);
            }
            return WaitingTransfer.super.apply(event, reasonCode, now);
        }

        @Override
        public Transfer recorded(Instant now) {
            return switch (sent) {
                case BankTransfer.InProgress inProgress -> inProgress.settle();
                case BankTransfer.ReturnedEarly returned -> returned.settleFirst(now);
            };
        }
    }

    record Return(ReturnableTransfer before, @Nullable String reasonCode, Instant since) implements WaitingTransfer {

        @Override
        public LedgerRequest request() {
            return LedgerRequest.RETURN;
        }

        @Override
        public String id() {
            return before.id();
        }

        @Override
        public Quote quote() {
            return before.quote();
        }

        @Override
        public Price price() {
            return before.price();
        }

        @Override
        public TransferStatus status() {
            return before.status();
        }

        @Override
        public @Nullable Cancellation cancellation() {
            return before.cancellation();
        }

        /** The money is on its way back already. Only a scheduled transfer then ends as the customer wants. */
        @Override
        public Transfer cancel(Instant now) {
            return switch (before) {
                case ScheduledTransfer scheduled ->
                    new Return(scheduled.withCancellation(Cancellation.REQUESTED), reasonCode, since);
                case BankTransfer.InProgress inProgress when cancellation() == null ->
                    new Return(inProgress.withCancellation(Cancellation.REJECTED), reasonCode, since);
                case BankTransfer.InProgress _ -> this;
                case BankTransfer.Settled _ -> WaitingTransfer.super.cancel(now);
            };
        }

        @Override
        public boolean returnReceived() {
            return before instanceof BankTransfer.Settled;
        }

        @Override
        public Transfer recorded(Instant now) {
            return switch (before) {
                case ScheduledTransfer scheduled -> scheduled.giveBack();
                case BankTransfer.InProgress inProgress -> inProgress.giveBack(reasonCode);
                case BankTransfer.Settled settled -> settled.giveBack(reasonCode);
            };
        }
    }
}
