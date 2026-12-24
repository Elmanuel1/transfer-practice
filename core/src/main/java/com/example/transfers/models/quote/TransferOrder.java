package com.example.transfers.models.quote;

import com.example.transfers.exception.PaymentDateNotAllowedException;
import com.example.transfers.exception.SameAccountException;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import lombok.With;
import org.jspecify.annotations.Nullable;

/**
 * What the customer asked for. The amount is in the sender's currency. Someone outside receives that currency too, unless
 * another one is asked for. One of our accounts can decide it, see {@link Account#receives}. Without a payment date, the money leaves today.
 * With a limit on the rate change, a later payment is converted at the rate of its day, unless that fell by more.
 */
@With
public record TransferOrder(
        String accountId,
        BigDecimal amount,
        Currency currency,
        Counterparty counterparty,
        @Nullable Currency receivedCurrency,
        @Nullable LocalDate paymentDate,
        @Nullable BigDecimal maxRateChangePercent,
        @Nullable String message) {

    public TransferOrder {
        amount = currency.exact(amount);
        maxRateChangePercent = maxRateChangePercent == null ? null : maxRateChangePercent.setScale(2);
    }

    /** One calendar for everyone: the day in UTC. */
    public static LocalDate dayOf(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC);
    }

    /** Known once {@link #completed} filled it in. For one of our accounts, {@link #receivedBy} comes first. */
    public Currency payoutCurrency() {
        return Objects.requireNonNull(receivedCurrency, "The received currency is not filled in yet");
    }

    /**
     * Fills in what the customer did not send. Someone outside then receives the sender's currency. Without a payment date, it
     * is today. The default limit on the rate counts only when the rate can still move.
     */
    public TransferOrder completed(TransferRules rules, Instant now) {
        LocalDate today = dayOf(now);
        LocalDate date = Objects.requireNonNullElse(paymentDate, today);
        LocalDate latestAllowed = today.plusDays(rules.maxDaysAhead());
        if (date.isBefore(today) || date.isAfter(latestAllowed)) {
            throw new PaymentDateNotAllowedException(date, today, latestAllowed);
        }
        TransferOrder withCurrency = receivedCurrency == null && counterparty instanceof Counterparty.Outside
                ? withReceivedCurrency(currency)
                : this;
        TransferOrder dated = withCurrency.withPaymentDate(date);
        boolean rateCanMove = dated.isForLater(now) && currency != dated.payoutCurrency();
        return rateCanMove && maxRateChangePercent == null
                ? dated.withMaxRateChangePercent(rules.defaultMaxRateChangePercent())
                : dated;
    }

    /** A date that came while the quote waited to be used is not later: the quote is still valid, so its price counts. */
    public boolean isForLater(Instant now) {
        return paymentDate != null && paymentDate.isAfter(dayOf(now));
    }

    /** The receiving account must hold the currency. Within one account, money can only go to another currency. */
    public TransferOrder receivedBy(Account receiver) {
        Currency received = Objects.requireNonNullElse(receivedCurrency, receiver.receives(currency));
        if (accountId.equals(receiver.id()) && received == currency) {
            throw new SameAccountException(accountId, currency.name());
        }
        receiver.requireCurrency(received);
        return withReceivedCurrency(received);
    }

    public Set<OptionalField> omittedFields() {
        Set<OptionalField> omitted = EnumSet.noneOf(OptionalField.class);
        if (receivedCurrency == null) {
            omitted.add(OptionalField.RECEIVED_CURRENCY);
        }
        if (paymentDate == null) {
            omitted.add(OptionalField.PAYMENT_DATE);
        }
        if (maxRateChangePercent == null) {
            omitted.add(OptionalField.MAX_RATE_CHANGE_PERCENT);
        }
        return Collections.unmodifiableSet(omitted);
    }

    TransferOrder without(Set<OptionalField> fields) {
        return withReceivedCurrency(fields.contains(OptionalField.RECEIVED_CURRENCY) ? null : receivedCurrency)
                .withPaymentDate(fields.contains(OptionalField.PAYMENT_DATE) ? null : paymentDate)
                .withMaxRateChangePercent(
                        fields.contains(OptionalField.MAX_RATE_CHANGE_PERCENT) ? null : maxRateChangePercent);
    }
}
