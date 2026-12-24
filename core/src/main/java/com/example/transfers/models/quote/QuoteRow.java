package com.example.transfers.models.quote;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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

    private static final String RECEIVED_CURRENCY = "received_currency";
    private static final String PAYMENT_DATE = "payment_date";
    private static final String MAX_RATE_CHANGE_PERCENT = "max_rate_change_percent";

    public static QuoteRow from(Quote quote) {
        TransferOrder requested = quote.requested();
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
                Stream.of(
                                requested.receivedCurrency() == null ? RECEIVED_CURRENCY : null,
                                requested.paymentDate() == null ? PAYMENT_DATE : null,
                                requested.maxRateChangePercent() == null ? MAX_RATE_CHANGE_PERCENT : null)
                        .filter(Objects::nonNull)
                        .collect(Collectors.joining(",")),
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
        Set<String> omitted = Set.of(omittedFields.split(","));
        TransferOrder requested = order.withReceivedCurrency(omitted.contains(RECEIVED_CURRENCY) ? null : received)
                .withPaymentDate(omitted.contains(PAYMENT_DATE) ? null : paymentDate)
                .withMaxRateChangePercent(omitted.contains(MAX_RATE_CHANGE_PERCENT) ? null : maxRateChangePercent);
        return new Quote(
                id,
                idempotencyKey,
                bank == null ? null : Bank.valueOf(bank),
                requested,
                order,
                new Price(sent.exact(fee), exchangeRate, receivedAmount, received),
                expiresAt.toInstant());
    }
}
