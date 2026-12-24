package com.example.transfers.apis.quote;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.TransferOrder;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record QuoteResponse(
        String id,
        String accountId,
        BigDecimal amount,
        Currency currency,
        CounterpartyResponse counterparty,
        @Nullable LocalDate paymentDate,
        @Nullable BigDecimal maxRateChangePercent,
        @Nullable String message,
        BigDecimal fee,
        BigDecimal exchangeRate,
        BigDecimal receivedAmount,
        Currency receivedCurrency,
        Instant expiresAt) {

    public static QuoteResponse from(Quote quote) {
        TransferOrder order = quote.order();
        Price price = quote.price();
        return new QuoteResponse(
                quote.id(),
                order.accountId(),
                order.amount(),
                order.currency(),
                CounterpartyResponse.from(order.counterparty()),
                order.paymentDate(),
                order.maxRateChangePercent(),
                order.message(),
                price.fee(),
                price.exchangeRate().stripTrailingZeros(),
                price.receivedAmount(),
                price.receivedCurrency(),
                quote.expiresAt());
    }
}
