package com.example.bankproxy.clients;

import com.example.bankproxy.models.payment.CancellationMessage;
import com.example.bankproxy.models.payment.PaymentOrder;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** What an answer says that it is about. A bank can leave out each part. */
public record AnswerReference(
        @Nullable String paymentId,
        @Nullable BigDecimal amount,
        @Nullable String currency,
        @Nullable String cancellationRequestId) {

    boolean fits(PaymentOrder order, @Nullable CancellationMessage message) {
        return (paymentId == null || paymentId.equals(order.id().value()))
                && (amount == null || amount.compareTo(order.amount()) == 0)
                && (currency == null || currency.equals(order.currency().name()))
                && (cancellationRequestId == null
                        || message == null
                        || cancellationRequestId.equals(message.id().value()));
    }
}
