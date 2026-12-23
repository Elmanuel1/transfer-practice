package com.example.transfers.models.transfer;

import com.example.transfers.models.ledger.TransferMovement;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/** Has a later payment date. The money is already held, so it cannot be short on the day. */
public record ScheduledTransfer(String id, Quote quote) implements Transfer {

    @Override
    public Price price() {
        return quote.price();
    }

    @Override
    public TransferStatus status() {
        return TransferStatus.SCHEDULED;
    }

    /** The payment date has come. The rate is the one of now. It counts only when the quote is repriced. */
    public TransferOutcome<? extends Transfer> send(BigDecimal exchangeRate) {
        Optional<Price> now = quote.priceAt(exchangeRate);
        if (now.isEmpty()) {
            return new TransferOutcome<>(new CancelledTransfer(id, quote), TransferMovement.cancel(this));
        }
        Price price = now.get();
        // A bank gets the held money. Inside, the hold becomes a move.
        if (quote.bank() == null) {
            CompletedTransfer completed = new CompletedTransfer(id, quote, price);
            return new TransferOutcome<>(
                    completed,
                    Stream.concat(TransferMovement.cancel(this).stream(), TransferMovement.move(completed).stream())
                            .toList());
        }
        BankTransfer.Pending pending = new BankTransfer.Pending(id, quote, price);
        return new TransferOutcome<>(pending, quote.isRepriced() ? TransferMovement.holdReceived(pending) : List.of());
    }
}
