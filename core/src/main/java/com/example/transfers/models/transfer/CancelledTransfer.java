package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Nothing was paid, and the money is back. The customer asked for it, or the rate had fallen by more than the customer allows on
 * the payment date.
 */
public record CancelledTransfer(String id, Quote quote, @Nullable Cancellation cancellation) implements Transfer {

    @Override
    public Price price() {
        return quote.price();
    }

    @Override
    public TransferStatus status() {
        return TransferStatus.CANCELLED;
    }

    @Override
    public Transfer cancel(Instant now) {
        return cancellation == null ? Transfer.super.cancel(now) : this;
    }
}
