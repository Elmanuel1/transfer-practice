package com.example.bankproxy.models.payment;

import com.example.bankproxy.exception.DifferentPaymentException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/**
 * What the bank should pay. It never changes. One that was cancelled before it reached the proxy has no instruction, so it can never
 * be sent.
 */
public record PaymentOrder(PaymentId id, BigDecimal amount, Currency currency, @Nullable PaymentInstruction instruction) {

    public PaymentOrder {
        amount = currency.exact(amount);
    }

    /** A repeat can have another sender, because a customer can move. The money has to go to the same place. */
    public void requireSameMoney(PaymentOrder repeated) {
        boolean sameReceiver = instruction == null
                || repeated.instruction == null
                || instruction.receiver().equals(repeated.instruction.receiver());
        if (!amount.equals(repeated.amount) || currency != repeated.currency || !sameReceiver) {
            throw new DifferentPaymentException(id.value());
        }
    }
}
