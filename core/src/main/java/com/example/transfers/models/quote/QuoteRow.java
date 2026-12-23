package com.example.transfers.models.quote;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;

/** A quote as the table stores it: one flat row. */
public record QuoteRow(
        String id,
        String idempotencyKey,
        String accountId,
        BigDecimal amount,
        String currency,
        String counterparty,
        @Nullable String counterpartyAccountNumber,
        @Nullable String counterpartyBank,
        String receivedCurrency,
        @Nullable LocalDate paymentDate,
        @Nullable BigDecimal maxRateChangePercent,
        @Nullable String message,
        @Nullable String bank,
        BigDecimal fee,
        BigDecimal exchangeRate,
        BigDecimal receivedAmount,
        OffsetDateTime expiresAt) {

    public static QuoteRow from(Quote quote) {
        TransferOrder order = quote.order();
        Price price = quote.price();
        Counterparty.Outside outside = order.counterparty() instanceof Counterparty.Outside found ? found : null;
        return new QuoteRow(
                quote.id(),
                quote.idempotencyKey(),
                order.accountId(),
                order.amount(),
                order.currency().name(),
                order.counterparty().reference(),
                outside == null ? null : outside.accountNumber(),
                outside == null ? null : outside.bank(),
                price.receivedCurrency().name(),
                order.paymentDate(),
                order.maxRateChangePercent(),
                order.message(),
                quote.bank() == null ? null : quote.bank().name(),
                price.fee(),
                price.exchangeRate(),
                price.receivedAmount(),
                quote.expiresAt().atOffset(ZoneOffset.UTC));
    }

    public Quote toQuote() {
        Currency sent = Currency.valueOf(currency);
        Currency received = Currency.valueOf(receivedCurrency);
        TransferOrder order = new TransferOrder(
                accountId,
                amount,
                sent,
                bank == null
                        ? new Counterparty.OurAccount(counterparty)
                        : new Counterparty.Outside(counterparty, counterpartyAccountNumber, counterpartyBank),
                received,
                paymentDate,
                maxRateChangePercent,
                message);
        return new Quote(
                id,
                idempotencyKey,
                bank == null ? null : Bank.valueOf(bank),
                order,
                new Price(sent.exact(fee), exchangeRate, receivedAmount, received),
                expiresAt.toInstant());
    }
}
