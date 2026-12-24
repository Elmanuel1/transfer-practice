package com.example.transfers.models.transfer;

import com.example.transfers.exception.TransferNotFoundException;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import java.time.Instant;
import java.util.List;

/** Money that a customer sends, as a quote said. It leaves through a bank, or moves at once to another of our accounts. */
public sealed interface Transfer permits ScheduledTransfer, CancelledTransfer, BankTransfer, CompletedTransfer {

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
    default List<AccountBalanceId> customerBalances() {
        return List.of(new AccountBalanceId(order().accountId(), order().currency()));
    }

    default boolean isConverted() {
        return order().currency() != price().receivedCurrency();
    }

    /** To a bank that was not asked to send it, this transfer does not exist. */
    default BankTransfer sentThrough(Bank reporting) {
        if (this instanceof BankTransfer sent && sent.quote().bank() == reporting) {
            return sent;
        }
        throw new TransferNotFoundException(id());
    }
}
