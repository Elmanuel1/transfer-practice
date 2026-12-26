package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;

/** The money is in another of our accounts. */
public record CompletedTransfer(String id, Quote quote, Price price) implements Transfer {

    @Override
    public TransferStatus status() {
        return TransferStatus.COMPLETED;
    }
}
