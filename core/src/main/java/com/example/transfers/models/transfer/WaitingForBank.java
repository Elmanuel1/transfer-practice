package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** The ledger took the money, and only the proxy of the bank knows whether it was paid. */
public record WaitingForBank(BankTransfer.InProgress payment, BankRequest request, Instant since) implements Transfer {

    @Override
    public String id() {
        return payment.id();
    }

    @Override
    public Quote quote() {
        return payment.quote();
    }

    @Override
    public Price price() {
        return payment.price();
    }

    @Override
    public TransferStatus status() {
        return payment.status();
    }

    @Override
    public @Nullable Cancellation cancellation() {
        return payment.cancellation();
    }

    /** The bank may still stop it, so the wish is saved. Once the bank refused, asking again changes nothing. */
    @Override
    public WaitingForBank cancel(Instant now) {
        return cancellation() == null
                ? new WaitingForBank(payment.withCancellation(Cancellation.REQUESTED), request, since)
                : this;
    }
}
