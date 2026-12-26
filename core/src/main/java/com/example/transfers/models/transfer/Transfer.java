package com.example.transfers.models.transfer;

import com.example.transfers.exception.BankEventNotApplicableException;
import com.example.transfers.exception.TransferNotFoundException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Money that a customer sends, as a quote said. It leaves through a bank, or moves at once to another of our accounts. */
public sealed interface Transfer
        permits CancelledTransfer, BankTransfer, CompletedTransfer, WaitingTransfer, HeldTransfer,
                ReturnableTransfer {

    String id();

    Quote quote();

    /** The price of the quote, unless the transfer was sent later at the rate of its payment date. */
    Price price();

    TransferStatus status();

    /**
     * Picks the route: inside, the money moves at once. Through a bank, it is held until the bank reports. Before its
     * payment date, it is held and waits.
     */
    static TransferOutcome<? extends Transfer> start(String id, Quote quote, Instant now) {
        quote.requireNotExpired(now);
        if (quote.order().isForLater(now)) {
            ScheduledTransfer scheduled = new ScheduledTransfer(id, quote);
            return new TransferOutcome<>(scheduled, TransferMovement.hold(scheduled));
        }
        if (quote.bank() == null) {
            CompletedTransfer completed = new CompletedTransfer(id, quote, quote.price());
            return new TransferOutcome<>(completed, TransferMovement.move(completed));
        }
        BankTransfer.Pending pending = new BankTransfer.Pending(id, quote, quote.price());
        return new TransferOutcome<>(pending, TransferMovement.hold(pending));
    }

    default TransferOrder order() {
        return quote().order();
    }

    /** The balances that this transfer changes. A bank is on the other side, unless it says otherwise. */
    default List<AccountBalanceId> accountBalances() {
        return List.of(new AccountBalanceId(order().accountId(), order().currency()));
    }

    default boolean isConverted() {
        return order().currency() != price().receivedCurrency();
    }

    /** True once the bank reported that the money came back. */
    default boolean returnReceived() {
        return false;
    }

    /** To a bank that was not asked to send it, this transfer does not exist. */
    default Transfer sentThrough(Bank reporting) {
        boolean neverSent = status() == TransferStatus.SCHEDULED || status() == TransferStatus.CANCELLED;
        if (neverSent || quote().bank() != reporting) {
            throw new TransferNotFoundException(id());
        }
        return this;
    }

    /** What a bank reports changes only a transfer that the bank has, and that waits for nothing. */
    default TransferOutcome<? extends Transfer> apply(BankEventType event, @Nullable String reasonCode) {
        throw new BankEventNotApplicableException(id(), status().name(), event.name());
    }
}
