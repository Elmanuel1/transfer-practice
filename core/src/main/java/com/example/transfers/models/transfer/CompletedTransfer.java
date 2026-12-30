package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import lombok.With;
import org.jspecify.annotations.Nullable;

/** The money is in another of our accounts. */
public record CompletedTransfer(String id, Quote quote, Price price, @With @Nullable Cancellation cancellation) implements Transfer {

    CompletedTransfer(String id, Quote quote, Price price) {
        this(id, quote, price, null);
    }

    @Override
    public TransferStatus status() {
        return TransferStatus.COMPLETED;
    }
}
