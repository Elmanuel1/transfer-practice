package com.example.transfers.models.transfer;

import com.example.transfers.exception.ReturnNotApplicableException;
import com.example.transfers.exception.TransferFinishedException;
import com.example.transfers.exception.TransferNotFoundException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** Money that a customer sends, as a quote said. It leaves through a bank, or moves at once to another of our accounts. */
public sealed interface Transfer
        permits CancelledTransfer, BankTransfer, CompletedTransfer, WaitingTransfer, WaitingForBank, HeldTransfer,
                UnsettledTransfer, ReturnableTransfer {

    String id();

    Quote quote();

    /** The price of the quote, unless the transfer was sent later at the rate of its payment date. */
    Price price();

    TransferStatus status();

    /** Null unless the customer asked to cancel. */
    @Nullable Cancellation cancellation();

    /**
     * Picks the route, and what to ask the ledger first. Inside, the money goes to the receiver at once. Through a bank
     * it is in transit until the bank reports, and before the payment date until that day.
     */
    static FirstRequest start(String id, Quote quote, Instant now) {
        quote.requireNotExpired(now);
        if (quote.order().isForLater(now)) {
            return new FirstRequest.Send(new ScheduledTransfer(id, quote), now);
        }
        if (quote.bank() == null) {
            return new FirstRequest.Pay(new CompletedTransfer(id, quote, quote.price()), now);
        }
        return new FirstRequest.Send(new BankTransfer.InProgress(id, quote, quote.price()), now);
    }

    default TransferOrder order() {
        return quote().order();
    }

    default boolean isConverted() {
        return order().currency() != price().receivedCurrency();
    }

    /** True once the bank reported that the money came back. */
    default boolean returnReceived() {
        return false;
    }

    /** Does not exist for a bank that has no part in it, or before its payment date. */
    default Transfer sentThrough(Bank reporting) {
        boolean notAtBank = status() == TransferStatus.SCHEDULED || status() == TransferStatus.CANCELLED;
        if (notAtBank || quote().bank() != reporting) {
            throw new TransferNotFoundException(id());
        }
        return this;
    }

    /**
     * What the transfer is, or waits for, after the customer asked to cancel it, once or again. Refuses it when the transfer
     * is finished, unless it was cancelled because the customer asked.
     */
    default Transfer cancel(Instant now) {
        throw new TransferFinishedException(id(), status().name());
    }

    /** What the transfer waits for after its bank sent the money back. Refuses it, unless the bank had paid. */
    default Transfer returned(@Nullable String reasonCode, Instant now) {
        throw new ReturnNotApplicableException(id(), status().name());
    }
}
