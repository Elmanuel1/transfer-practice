package com.example.transfers.models.quote;

import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;

/** What a customer can leave out of an order, and we then fill in. The names are stored. */
@RequiredArgsConstructor
public enum OptionalField {
    RECEIVED_CURRENCY(order -> order.receivedCurrency() == null),
    PAYMENT_DATE(order -> order.paymentDate() == null),
    MAX_RATE_CHANGE_PERCENT(order -> order.maxRateChangePercent() == null);

    private final Predicate<TransferOrder> leftOut;

    boolean isLeftOutOf(TransferOrder order) {
        return leftOut.test(order);
    }
}
