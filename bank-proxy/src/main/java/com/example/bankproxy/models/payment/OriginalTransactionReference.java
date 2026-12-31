package com.example.bankproxy.models.payment;

import java.math.BigDecimal;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Names what a message of the bank is about, as far as the bank says it. */
public record OriginalTransactionReference(
        @Nullable String paymentId,
        @Nullable BigDecimal amount,
        @Nullable String currency,
        @Nullable String cancellationRequestId) {

    /** More digits than any amount has. Without a limit, a short text such as 1e999999999 would fill the memory. */
    private static final int MOST_DIGITS = 38;

    private static final Pattern CURRENCY = Pattern.compile("[!-~]{1,64}");
    private static final Pattern REQUEST_ID = Pattern.compile("[!-~]{1,255}");

    /** Returns whether the table can keep it as it is. It can still be about something else. */
    public boolean isWellFormed() {
        return (amount == null || (amount.precision() <= MOST_DIGITS && Math.abs(amount.scale()) <= MOST_DIGITS))
                && (currency == null || CURRENCY.matcher(currency).matches())
                && (cancellationRequestId == null || REQUEST_ID.matcher(cancellationRequestId).matches());
    }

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
