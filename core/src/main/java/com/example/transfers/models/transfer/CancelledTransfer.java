package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;

/** When it was to be sent, the rate had fallen by more than the customer allows. It was never sent, and nothing is held. */
public record CancelledTransfer(String id, Quote quote) implements Transfer {

    @Override
    public Price price() {
        return quote.price();
    }

    @Override
    public TransferStatus status() {
        return TransferStatus.CANCELLED;
    }
}
