package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventTooEarlyException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Takes the money from the sender. Only this can be refused: every later request moves money that we have. */
public sealed interface FirstRequest extends WaitingTransfer {

    /** Nothing was moved, so there is nothing to give back. */
    default TransferOutcome<BankTransfer.Rejected> refused(String reasonCode) {
        return new TransferOutcome<>(new BankTransfer.Rejected(id(), quote(), price(), reasonCode), List.of());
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
}
