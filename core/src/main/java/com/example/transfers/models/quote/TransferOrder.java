package com.example.transfers.models.quote;

import com.example.transfers.exception.PaymentDateNotAllowedException;
import com.example.transfers.exception.SameAccountException;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;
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
        if (receivedCurrency == null && counterparty instanceof Counterparty.Outside) {
            receivedCurrency = currency;
        }
    }

    /** One calendar for everyone: the day in UTC. */
    public static LocalDate dayOf(Instant now) {
        return LocalDate.ofInstant(now, ZoneOffset.UTC);
    }

    /** Known at once for someone outside. For one of our accounts, {@link #receivedBy} comes first. */
    public Currency payoutCurrency() {
        return Objects.requireNonNull(receivedCurrency, "The receiving account has not set the currency yet");
    }

    /** Fills in what the customer left open. The default limit counts only when the rate can still move. */
    public TransferOrder completed(TransferRules rules, Instant now) {
        TransferOrder dated = dated(now, rules.maxDaysAhead());
        boolean rateCanMove = dated.isForLater(now) && currency != payoutCurrency();
        return rateCanMove && maxRateChangePercent == null
                ? dated.withMaxRateChangePercent(rules.defaultMaxRateChangePercent())
                : dated;
    }

    /** Without a payment date, it is today. The limit only decides if the date is allowed. */
    TransferOrder dated(Instant now, int maxDaysAhead) {
        LocalDate today = dayOf(now);
        LocalDate date = Objects.requireNonNullElse(paymentDate, today);
        LocalDate latestAllowed = today.plusDays(maxDaysAhead);
        if (date.isBefore(today) || date.isAfter(latestAllowed)) {
            throw new PaymentDateNotAllowedException(date, today, latestAllowed);
        }
        return withPaymentDate(date);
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

    /** A repeat that leaves open what we filled in asks for the same thing. */
    boolean isRepeatedBy(TransferOrder repeat) {
        return equals(repeat.withReceivedCurrency(
                        repeat.receivedCurrency == null ? receivedCurrency : repeat.receivedCurrency)
                .withPaymentDate(repeat.paymentDate == null ? paymentDate : repeat.paymentDate)
                .withMaxRateChangePercent(
                        repeat.maxRateChangePercent == null ? maxRateChangePercent : repeat.maxRateChangePercent));
    }
}
