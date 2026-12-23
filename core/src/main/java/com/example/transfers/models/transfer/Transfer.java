package com.example.transfers.models.transfer;

import com.example.transfers.exception.TransferNotFoundException;
import com.example.transfers.models.account.BalanceId;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Money that a customer sends, as a quote said. It leaves through a bank, or moves at once to another of our accounts. */
public sealed interface Transfer permits ScheduledTransfer, CancelledTransfer, BankTransfer, CompletedTransfer {

    String id();

    Quote quote();

    /** The price of the quote, unless the transfer was sent at the rate of that moment. */
    Price price();

    TransferStatus status();

    /**
     * Picks the route: inside, the money moves at once. Through a bank, it is held until the bank reports. Before its
     * payment date, it is held and waits. The rate is the one of now. When it fell by more than the customer allows,
     * nothing moves.
     */
    static TransferOutcome<? extends Transfer> start(String id, Quote quote, BigDecimal exchangeRate, Instant now) {
        quote.requireNotExpired(now);
        if (quote.order().isForLater(now)) {
            ScheduledTransfer scheduled = new ScheduledTransfer(id, quote);
            return new TransferOutcome<>(scheduled, TransferMovement.hold(scheduled));
        }
        Optional<Price> price = quote.priceAt(exchangeRate);
        if (price.isEmpty()) {
            return new TransferOutcome<>(new CancelledTransfer(id, quote), List.of());
        }
        if (quote.bank() == null) {
            CompletedTransfer completed = new CompletedTransfer(id, quote, price.get());
            return new TransferOutcome<>(completed, TransferMovement.move(completed));
        }
        BankTransfer.Pending pending = new BankTransfer.Pending(id, quote, price.get());
        return new TransferOutcome<>(pending, TransferMovement.hold(pending));
    }

    default TransferOrder order() {
        return quote().order();
    }

    /** The balances that this transfer changes. A bank is on the other side, unless it says otherwise. */
    default List<BalanceId> customerBalances() {
        return List.of(new BalanceId(order().accountId(), order().currency()));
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
