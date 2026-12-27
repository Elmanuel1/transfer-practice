package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventTooEarlyException;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Takes the money from the sender. Only this can be refused: every later request moves money that we have. */
public sealed interface FirstRequest extends WaitingTransfer {

    /** Nothing was moved, so there is nothing to give back, and nothing to cancel either. */
    default BankTransfer.Rejected refused(String reasonCode) {
        Cancellation decided = cancellation() == null ? null : Cancellation.REJECTED;
        return new BankTransfer.Rejected(id(), quote(), price(), reasonCode, decided);
    }

    @Override
    default Transfer apply(BankEventType event, @Nullable String reasonCode, Instant now) {
        throw new BankEventTooEarlyException(id(), event.name());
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
        public @Nullable Cancellation cancellation() {
            return paid.cancellation();
        }

        /** Too late: the ledger is moving the money to the receiver. */
        @Override
        public Transfer cancel(Instant now) {
            return new Pay(paid.withCancellation(Cancellation.REJECTED), since);
        }

        @Override
        public CompletedTransfer recorded(Instant now) {
            return paid;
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
            return sent instanceof ScheduledTransfer ? TransferStatus.SCHEDULED : TransferStatus.PENDING;
        }

        @Override
        public @Nullable Cancellation cancellation() {
            return sent.cancellation();
        }

        /** The ledger may have the money. So the wish is saved, and the money goes back once the ledger has said so. */
        @Override
        public Send cancel(Instant now) {
            return new Send(sent.withCancellation(Cancellation.REQUESTED), since);
        }

        @Override
        public Transfer recorded(Instant now) {
            return cancellation() == null ? sent : giveBack(null, now);
        }

        /** No bank has it yet, so the money goes back. A scheduled transfer still has time until its payment date. */
        @Override
        public Transfer recordedLate(String reasonCode, Instant now) {
            return sent instanceof ScheduledTransfer || cancellation() != null
                    ? recorded(now)
                    : giveBack(reasonCode, now);
        }

        private WaitingTransfer.Return giveBack(@Nullable String reasonCode, Instant now) {
            return switch (sent) {
                case BankTransfer.InProgress inProgress -> new WaitingTransfer.Return(inProgress, reasonCode, now);
                case ScheduledTransfer scheduled -> new WaitingTransfer.Return(scheduled, reasonCode, now);
            };
        }
    }
}
