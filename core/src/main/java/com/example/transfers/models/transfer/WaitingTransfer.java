package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventNotApplicableException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Has asked the ledger to move the money, and has no answer yet. */
public sealed interface WaitingTransfer extends Transfer
        permits FirstRequest, WaitingTransfer.DeliverInside, WaitingTransfer.Deliver, WaitingTransfer.Return {

    LedgerRequest request();

    Instant since();

    /** The ledger did it. An early return waits for its next request from now on. */
    TransferOutcome<? extends Transfer> recorded(Instant now);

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
        public List<AccountBalanceId> accountBalances() {
            return new CompletedTransfer(id(), quote(), price).accountBalances();
        }

        @Override
        public TransferOutcome<CompletedTransfer> recorded(Instant now) {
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
        public boolean returnReceived() {
            return sent.returnReceived();
        }

        /** A return can arrive before the ledger answers. It is kept, and follows. */
        @Override
        public Transfer apply(BankEventType event, @Nullable String reasonCode, Instant now) {
            if (event == BankEventType.RETURNED && sent instanceof BankTransfer.Pending pending) {
                return new Deliver(pending.returnEarly(reasonCode), since);
            }
            return WaitingTransfer.super.apply(event, reasonCode, now);
        }

        @Override
        public TransferOutcome<? extends Transfer> recorded(Instant now) {
            return switch (sent) {
                case BankTransfer.Pending pending -> pending.settle();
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
        public boolean returnReceived() {
            return before instanceof BankTransfer.Settled;
        }

        @Override
        public TransferOutcome<? extends Transfer> recorded(Instant now) {
            return switch (before) {
                case ScheduledTransfer scheduled -> scheduled.cancel();
                case BankTransfer.Pending pending -> pending.reject(reasonCode);
                case BankTransfer.Settled settled -> settled.giveBack(reasonCode);
            };
        }
    }
}
