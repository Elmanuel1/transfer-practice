package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventNotApplicableException;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * A transfer to someone outside, sent through a bank. One record per state. A state has only the moves that are legal
 * from it, so an illegal move does not compile.
 */
public sealed interface BankTransfer extends Transfer {

    record Pending(String id, Quote quote, Price price)
            implements BankTransfer, HeldTransfer, UnsettledTransfer, ReturnableTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.PENDING;
        }

        TransferOutcome<Settled> settle() {
            return new TransferOutcome<>(new Settled(id, quote, price), TransferMovement.post(this));
        }

        TransferOutcome<Rejected> reject(@Nullable String reasonCode) {
            return new TransferOutcome<>(
                    new Rejected(id, quote, price, reasonCode), TransferMovement.cancel(this));
        }

        TransferOutcome<ReturnedEarly> returnEarly(@Nullable String reasonCode) {
            return new TransferOutcome<>(new ReturnedEarly(id, quote, price, reasonCode), List.of());
        }
    }

    /**
     * The bank reported the return before the settlement. The return proves that the bank settled the transfer, so
     * settling is the only move left.
     */
    record ReturnedEarly(String id, Quote quote, Price price, @Nullable String reasonCode)
            implements BankTransfer, UnsettledTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.PENDING;
        }

        TransferOutcome<Returned> settle() {
            return new TransferOutcome<>(
                    new Returned(id, quote, price, reasonCode),
                    Stream.concat(TransferMovement.post(this).stream(), TransferMovement.giveBack(this).stream())
                            .toList());
        }

        /** The ledger gives the money to the bank first. Then it waits to go back to the sender. */
        TransferOutcome<WaitingTransfer.Return> settleFirst(Instant now) {
            return new TransferOutcome<>(
                    new WaitingTransfer.Return(new Settled(id, quote, price), reasonCode, now),
                    TransferMovement.post(this));
        }
    }

    record Settled(String id, Quote quote, Price price) implements BankTransfer, ReturnableTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.SETTLED;
        }

        TransferOutcome<Returned> giveBack(@Nullable String reasonCode) {
            return new TransferOutcome<>(
                    new Returned(id, quote, price, reasonCode), TransferMovement.giveBack(this));
        }
    }

    record Rejected(String id, Quote quote, Price price, @Nullable String reasonCode) implements BankTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.REJECTED;
        }
    }

    record Returned(String id, Quote quote, Price price, @Nullable String reasonCode) implements BankTransfer {

        @Override
        public TransferStatus status() {
            return TransferStatus.RETURNED;
        }
    }

    @Override
    default boolean returnReceived() {
        return this instanceof ReturnedEarly || this instanceof Returned;
    }

    /** The state and the event are known only when the request arrives, so an event can be refused only here. */
    @Override
    default TransferOutcome<? extends BankTransfer> apply(BankEventType event, @Nullable String reasonCode) {
        return switch (this) {
            case Pending pending ->
                switch (event) {
                    case SETTLED -> pending.settle();
                    case REJECTED -> pending.reject(reasonCode);
                    case RETURNED -> pending.returnEarly(reasonCode);
                };
            case ReturnedEarly returnedEarly ->
                switch (event) {
                    case SETTLED -> returnedEarly.settle();
                    case REJECTED, RETURNED -> throw notApplicable("PENDING with a return received", event);
                };
            case Settled settled ->
                switch (event) {
                    case RETURNED -> settled.giveBack(reasonCode);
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
