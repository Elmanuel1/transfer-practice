package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A transfer as the table stores it: one flat row for every state. The rest is in its quote. */
public record TransferRow(
        String transferId,
        String quoteId,
        String status,
        boolean returnReceived,
        @Nullable String reasonCode,
        BigDecimal usedExchangeRate,
        BigDecimal paidAmount,
        @Nullable String waitingFor,
        @Nullable OffsetDateTime waitingSince,
        @Nullable String cancellation) {

    public static TransferRow from(Transfer transfer) {
        String waitingFor = null;
        Instant since = null;
        if (transfer instanceof WaitingTransfer waiting) {
            waitingFor = waiting.request().name();
            since = waiting.since();
        }
        if (transfer instanceof WaitingForBank waiting) {
            waitingFor = waiting.request().name();
            since = waiting.since();
        }
        return new TransferRow(
                transfer.id(),
                transfer.quote().id(),
                transfer.status().name(),
                transfer.returnReceived(),
                reasonCodeOf(transfer),
                transfer.price().exchangeRate(),
                transfer.price().receivedAmount(),
                waitingFor,
                since == null ? null : since.atOffset(ZoneOffset.UTC),
                transfer.cancellation() == null ? null : transfer.cancellation().name());
    }

    public Transfer toTransfer(Quote quote) {
        Price price = quote.price().withExchangeRate(usedExchangeRate).withReceivedAmount(paidAmount);
        Cancellation wish = cancellation == null ? null : Cancellation.valueOf(cancellation);
        Transfer state = switch (TransferStatus.valueOf(status)) {
            case SCHEDULED -> new ScheduledTransfer(transferId, quote, wish);
            case CANCELLED -> new CancelledTransfer(transferId, quote, wish);
            case COMPLETED -> new CompletedTransfer(transferId, quote, price, wish);
            // PENDING is a first request, made below. Without one, the version before IN_PROGRESS saved the row, and a bank has the payment.
            case PENDING, IN_PROGRESS ->
                returnReceived
                        ? new BankTransfer.ReturnedEarly(transferId, quote, price, reasonCode, wish)
                        : new BankTransfer.InProgress(transferId, quote, price, wish);
            case SETTLED -> new BankTransfer.Settled(transferId, quote, price, wish);
            case REJECTED -> new BankTransfer.Rejected(transferId, quote, price, reasonCode, wish);
            case RETURNED -> new BankTransfer.Returned(transferId, quote, price, reasonCode, wish);
        };
        if (waitingFor == null) {
            return state;
        }
        Instant since = Objects.requireNonNull(waitingSince).toInstant();
        if (BankRequest.has(waitingFor)) {
            return new WaitingForBank((BankTransfer.InProgress) state, BankRequest.valueOf(waitingFor), since);
        }
        // A request that does not fit the state fails here. No app saves one.
        return switch (LedgerRequest.valueOf(waitingFor)) {
            case PAY -> new FirstRequest.Pay(new CompletedTransfer(transferId, quote, price, wish), since);
            case SEND -> new FirstRequest.Send((HeldTransfer) state, since);
            case DELIVER ->
                state instanceof ScheduledTransfer scheduled
                        ? new WaitingTransfer.DeliverInside(scheduled, price, since)
                        : new WaitingTransfer.Deliver((UnsettledTransfer) state, since);
            case RETURN -> new WaitingTransfer.Return((ReturnableTransfer) state, reasonCode, since);
        };
    }

    private static @Nullable String reasonCodeOf(Transfer transfer) {
        return switch (transfer) {
            case BankTransfer.Rejected rejected -> rejected.reasonCode();
            case BankTransfer.ReturnedEarly returned -> returned.reasonCode();
            case BankTransfer.Returned returned -> returned.reasonCode();
            case WaitingTransfer.Return waiting -> waiting.reasonCode();
            case WaitingTransfer.Deliver waiting -> reasonCodeOf(waiting.sent());
            case FirstRequest _,
                    WaitingForBank _,
                    WaitingTransfer.DeliverInside _,
                    ScheduledTransfer _,
                    CancelledTransfer _,
                    CompletedTransfer _,
                    BankTransfer.InProgress _,
                    BankTransfer.Settled _ -> null;
        };
    }
}
