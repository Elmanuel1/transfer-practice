package com.example.transfers.models.transfer;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Has asked the ledger to move the money, and has no answer yet. One record per request. */
public sealed interface WaitingTransfer extends Transfer {

    LedgerRequest request();

    Instant since();

    /** The ledger did it. An early return waits for its next request from now on. */
    TransferOutcome<? extends Transfer> recorded(Instant now);

    /** Takes the money from the sender. Only this can be refused: every later request moves money that we have. */
    sealed interface FirstRequest extends WaitingTransfer {

        /** Nothing was moved, so there is nothing to give back. */
        default TransferOutcome<BankTransfer.Rejected> refused(String reasonCode) {
            return new TransferOutcome<>(new BankTransfer.Rejected(id(), quote(), price(), reasonCode), List.of());
        }
    }

    record Pay(CompletedTransfer paid, Instant since) implements FirstRequest {

        @Override
        public LedgerRequest request() {
            return LedgerRequest.PAY;
        }

        @Override
        public String id() {
            return paid.id();
        }

        @Override
        public Quote quote() {
            return paid.quote();
        }

        @Override
        public Price price() {
            return paid.price();
        }

        @Override
        public TransferStatus status() {
            return TransferStatus.PENDING;
        }

        @Override
        public List<AccountBalanceId> accountBalances() {
            return paid.accountBalances();
        }

        @Override
        public TransferOutcome<CompletedTransfer> recorded(Instant now) {
            return new TransferOutcome<>(paid, TransferMovement.move(paid));
        }
    }

    record Send(HeldTransfer sent, Instant since) implements FirstRequest {

        @Override
        public LedgerRequest request() {
            return LedgerRequest.SEND;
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
        public TransferOutcome<HeldTransfer> recorded(Instant now) {
            return new TransferOutcome<>(sent, TransferMovement.hold(sent));
        }
    }

    /** The price is the one that the receiver gets. A scheduled transfer can have a new one on its payment date. */
    record Deliver(HeldTransfer held, Price price, Instant since) implements WaitingTransfer {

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
        public boolean returnReceived() {
            return held.returnReceived();
        }

        /** Those of the paid transfer: one of our accounts that receives it is among them. */
        @Override
        public List<AccountBalanceId> accountBalances() {
            return new CompletedTransfer(id(), quote(), price).accountBalances();
        }

        @Override
        public TransferOutcome<? extends Transfer> recorded(Instant now) {
            return switch (held) {
                case ScheduledTransfer scheduled -> scheduled.complete(price);
                case BankTransfer.Pending pending -> pending.settle();
                case BankTransfer.ReturnedEarly returned -> returned.settleFirst(now);
            };
        }
    }

    record Return(ReturnableTransfer held, @Nullable String reasonCode, Instant since) implements WaitingTransfer {

        @Override
        public LedgerRequest request() {
            return LedgerRequest.RETURN;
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
        public Price price() {
            return held.price();
        }

        @Override
        public TransferStatus status() {
            return held.status();
        }

        @Override
        public boolean returnReceived() {
            return held instanceof BankTransfer.Settled;
        }

        @Override
        public TransferOutcome<? extends Transfer> recorded(Instant now) {
            return switch (held) {
                case ScheduledTransfer scheduled -> scheduled.cancel();
                case BankTransfer.Pending pending -> pending.reject(reasonCode);
                case BankTransfer.Settled settled -> settled.giveBack(reasonCode);
            };
        }
    }
}
