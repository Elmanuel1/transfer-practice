package com.example.bankproxy.models.payment;

import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** The payment, and its cancellation request, that a message of the bank is about, as the bank names them. It can leave out each part. */
public record OriginalTransactionReference(
        @Nullable String paymentId,
        @Nullable BigDecimal amount,
        @Nullable String currency,
        @Nullable String cancellationRequestId) {

    /** Without an id, it can only be about the first one. */
    public boolean refersTo(CancellationMessage message) {
        return cancellationRequestId == null
                ? message.number() == 1
                : cancellationRequestId.equals(message.id().value());
    }

    public boolean matches(PaymentOrder order, @Nullable CancellationMessage message) {
        return (paymentId == null || paymentId.equals(order.id().value()))
                && (amount == null || amount.compareTo(order.amount()) == 0)
                && (currency == null || currency.equals(order.currency().name()))
                && (cancellationRequestId == null
                        || message == null
                        || cancellationRequestId.equals(message.id().value()));
    }
}
