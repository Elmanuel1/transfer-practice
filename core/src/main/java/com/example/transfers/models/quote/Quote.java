package com.example.transfers.models.quote;

import com.example.transfers.exception.IdempotencyKeyReusedException;
import com.example.transfers.exception.QuoteExpiredException;
import com.example.transfers.models.bank.Bank;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What the customer asked for and what it costs. It never changes and moves no money. A transfer is created from it, once.
 * The bank is the one that would send the money. Without a bank, the receiver is one of our accounts.
 */
public record Quote(
        String id, String idempotencyKey, @Nullable Bank bank, TransferOrder order, Price price, Instant expiresAt) {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public void requireNotExpired(Instant now) {
        if (!now.isBefore(expiresAt)) {
            throw new QuoteExpiredException(id);
        }
    }

    /** The customer set a limit, so the rate at the moment of sending counts. Otherwise this price stays fixed. */
    public boolean isRepriced() {
        return order.maxRateChangePercent() != null && order.currency() != price.receivedCurrency();
    }

    /** The price to send at, when this is the rate now. Empty when the rate fell by more than the customer allows. */
    public Optional<Price> priceAt(BigDecimal exchangeRate) {
        BigDecimal limit = order.maxRateChangePercent();
        if (limit == null || !isRepriced()) {
            return Optional.of(price);
        }
        BigDecimal lowest = price.exchangeRate().multiply(HUNDRED.subtract(limit)).movePointLeft(2);
        BigDecimal received = price.receivedCurrency().round(order.amount().multiply(exchangeRate), RoundingMode.DOWN);
        if (exchangeRate.compareTo(lowest) < 0 || received.signum() <= 0) {
            return Optional.empty();
        }
        return Optional.of(price.withExchangeRate(exchangeRate).withReceivedAmount(received));
    }

    public Quote replayFor(TransferOrder repeat) {
        if (!order.isRepeatedBy(repeat)) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        return this;
    }
}
