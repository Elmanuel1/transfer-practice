package com.example.bankclient.models.payment;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** What a bank has to pay. The id is the one of the transfer, and the amount is what the receiver gets. */
public record PaymentOrder(
        String id, BigDecimal amount, Currency currency, Sender sender, Receiver receiver, @Nullable String message) {

    /** So no log line can show who pays whom, or what they write. */
    @Override
    public String toString() {
        return "PaymentOrder[" + id + "]";
    }
}
