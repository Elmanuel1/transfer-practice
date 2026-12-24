package com.example.transfers.models.transfer;

import com.example.transfers.models.quote.Price;
import com.example.transfers.models.quote.Quote;
import java.math.BigDecimal;
import org.jspecify.annotations.Nullable;

/** A transfer as the table stores it: one flat row for every state. The rest is in its quote. */
public record TransferRow(
        String transferId,
        String quoteId,
        String status,
        boolean returnReceived,
        @Nullable String reasonCode,
        BigDecimal usedExchangeRate,
        BigDecimal paidAmount) {

    public static TransferRow from(Transfer transfer) {
        String reasonCode =
                switch (transfer) {
                    case BankTransfer.Rejected rejected -> rejected.reasonCode();
                    case BankTransfer.ReturnedEarly returned -> returned.reasonCode();
                    case BankTransfer.Returned returned -> returned.reasonCode();
                    default -> null;
                };
        return new TransferRow(
                transfer.id(),
                transfer.quote().id(),
                transfer.status().name(),
                transfer instanceof BankTransfer sent && sent.returnReceived(),
                reasonCode,
                transfer.price().exchangeRate(),
                transfer.price().receivedAmount());
    }

    public Transfer toTransfer(Quote quote) {
        Price price = quote.price().withExchangeRate(usedExchangeRate).withReceivedAmount(paidAmount);
        return switch (TransferStatus.valueOf(status)) {
            case SCHEDULED -> new ScheduledTransfer(transferId, quote);
            case CANCELLED -> new CancelledTransfer(transferId, quote);
            case COMPLETED -> new CompletedTransfer(transferId, quote, price);
            case PENDING ->
                returnReceived
                        ? new BankTransfer.ReturnedEarly(transferId, quote, price, reasonCode)
                        : new BankTransfer.Pending(transferId, quote, price);
            case SETTLED -> new BankTransfer.Settled(transferId, quote, price);
            case REJECTED -> new BankTransfer.Rejected(transferId, quote, price, reasonCode);
            case RETURNED -> new BankTransfer.Returned(transferId, quote, price, reasonCode);
        };
    }
}
