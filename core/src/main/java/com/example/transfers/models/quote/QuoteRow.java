package com.example.transfers.models.quote;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** A quote as the table stores it: one flat row. */
public record QuoteRow(
        String id,
        String idempotencyKey,
        String accountId,
        BigDecimal amount,
        String currency,
        @Nullable String receiverAccountId,
        @Nullable String receiverName,
        @Nullable String receiverAccountNumber,
        @Nullable String receiverBank,
        String receivedCurrency,
        @Nullable LocalDate paymentDate,
        @Nullable BigDecimal maxRateChangePercent,
        @Nullable String message,
        String omittedFields,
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
                order.counterparty() instanceof Counterparty.OurAccount(String receiver) ? receiver : null,
                outside == null ? null : outside.name(),
                outside == null ? null : outside.accountNumber(),
                outside == null ? null : outside.bank(),
                price.receivedCurrency().name(),
                order.paymentDate(),
                order.maxRateChangePercent(),
                order.message(),
                quote.omittedFields().stream().sorted().map(Enum::name).collect(Collectors.joining(",")),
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
                receiverAccountId == null
                        ? new Counterparty.Outside(
                                Objects.requireNonNull(receiverName), receiverAccountNumber, receiverBank)
                        : new Counterparty.OurAccount(receiverAccountId),
                received,
                paymentDate,
                maxRateChangePercent,
                message);
        Set<OptionalField> omitted = omittedFields.isEmpty()
                ? Set.of()
                : Arrays.stream(omittedFields.split(",")).map(OptionalField::valueOf).collect(Collectors.toUnmodifiableSet());
        return new Quote(
                id,
                idempotencyKey,
                bank == null ? null : Bank.valueOf(bank),
                order,
                omitted,
                new Price(sent.exact(fee), exchangeRate, receivedAmount, received),
                expiresAt.toInstant());
    }
}
