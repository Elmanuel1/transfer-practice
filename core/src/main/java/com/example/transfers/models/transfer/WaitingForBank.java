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

    public boolean isCancelledByCustomer() {
        return cancellation() == Cancellation.REQUESTED;
    }

    /** The bank may still stop it, so the wish is saved. Once the bank refused, asking again changes nothing. */
    @Override
    public WaitingForBank cancel(Instant now) {
        return cancellation() == null
                ? new WaitingForBank(payment.withCancellation(Cancellation.REQUESTED), request, since)
                : this;
    }

    /** The proxy sent it, or tried to. When its bank refused to cancel it, the wish of the customer ends here. */
    public WaitingForBank sent(boolean cancellationRejected, Instant now) {
        BankTransfer.InProgress after = cancellationRejected ? withoutOpenWish() : payment;
        return new WaitingForBank(after, BankRequest.RESULT, request == BankRequest.RESULT ? since : now);
    }

    public WaitingTransfer paid(Instant now) {
        return new WaitingTransfer.Deliver(withoutOpenWish(), now);
    }

    /** The money goes back, and not because the customer wanted it. */
    public WaitingTransfer notPaid(@Nullable String reasonCode, Instant now) {
        return new WaitingTransfer.Return(withoutOpenWish(), reasonCode, now);
    }

    public WaitingTransfer cancelledByCustomer(Instant now) {
        return new WaitingTransfer.Return(payment.withCancellation(Cancellation.REQUESTED), null, now);
    }

    private BankTransfer.InProgress withoutOpenWish() {
        return isCancelledByCustomer() ? payment.withCancellation(Cancellation.REJECTED) : payment;
    }
}
