package com.example.transfers.models.quote;

import com.example.transfers.exception.AmountTooSmallException;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.math.RoundingMode;
import lombok.With;

/** What a transfer costs and what the receiver gets. The fee is in the sender's currency, on top of the amount. */
@With
public record Price(BigDecimal fee, BigDecimal exchangeRate, BigDecimal receivedAmount, Currency receivedCurrency) {

    public Price {
        receivedAmount = receivedCurrency.exact(receivedAmount);
    }

    /** Both roundings are in our favour, so we never pay out a part of a cent that nobody paid. */
    public static Price of(TransferOrder order, BigDecimal exchangeRate, BigDecimal feeRate) {
        Currency receivedCurrency = order.payoutCurrency();
        BigDecimal received = receivedCurrency.round(order.amount().multiply(exchangeRate), RoundingMode.DOWN);
        if (received.signum() <= 0) {
            throw new AmountTooSmallException(order.amount(), receivedCurrency.name());
        }
        return new Price(
                order.currency().round(order.amount().multiply(feeRate), RoundingMode.UP),
                exchangeRate,
                received,
                receivedCurrency);
    }
}
