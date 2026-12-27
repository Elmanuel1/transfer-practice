package com.example.bankproxy.models.payment;

import com.example.bankproxy.exception.DifferentPaymentException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** What the bank should pay, and to whom. It never changes. */
public record PaymentOrder(
        PaymentId id, BigDecimal amount, Currency currency, Sender sender, Receiver receiver, @Nullable PersonalData message) {

    public PaymentOrder {
        amount = currency.exact(amount);
    }

    /** A repeat can have another sender, because a customer can move. The money has to go to the same place. */
    public void requireSameMoney(PaymentOrder repeated) {
        if (!amount.equals(repeated.amount) || currency != repeated.currency || !receiver.equals(repeated.receiver)) {
            throw new DifferentPaymentException(id.value());
        }
    }
}
