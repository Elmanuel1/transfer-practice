package com.example.transfers.apis.quote;

import com.example.transfers.config.StorableText;
import jakarta.validation.constraints.PositiveOrZero;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.quote.TransferOrder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

record CreateQuoteRequest(
        @NotBlank @StorableText String accountId,
        @NotNull @Positive @DecimalMax(MAX_AMOUNT) @Digits(integer = 11, fraction = 3) BigDecimal amount,
        @NotNull Currency currency,
        @NotNull @Valid CounterpartyRequest counterparty,
        @Nullable Currency receivedCurrency,
        @Nullable LocalDate paymentDate,
        @Nullable @PositiveOrZero @Digits(integer = 2, fraction = 2) BigDecimal maxRateChangePercent,
        @Nullable @Size(min = 1, max = 140) @StorableText String message) {

    /** Keeps an amount and its fee within what the database can store, also after conversion. */
    private static final String MAX_AMOUNT = "10000000000";

    TransferOrder toOrder() {
        return new TransferOrder(
                accountId, amount, currency, counterparty.toCounterparty(), receivedCurrency, paymentDate, maxRateChangePercent, message);
    }
}
