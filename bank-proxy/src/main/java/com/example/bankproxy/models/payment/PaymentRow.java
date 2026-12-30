package com.example.bankproxy.models.payment;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A payment as the table stores it: one flat row for every state. */
public record PaymentRow(
        String id,
        BigDecimal amount,
        String currency,
        String senderAccountId,
        String senderName,
        String senderStreet,
        String senderPostcode,
        String senderTown,
        String senderCountry,
        String receiverName,
        String receiverBank,
        String receiverAccountNumber,
        @Nullable String message,
        String status,
        @Nullable String reasonCode,
        @Nullable String cancelledBy,
        int sends,
        @Nullable OffsetDateTime firstSentAt,
        @Nullable OffsetDateTime lastSentAt,
        @Nullable OffsetDateTime nextCallAt) {

    public static PaymentRow from(Payment.Pending payment) {
        PaymentOrder order = payment.order();
        return new PaymentRow(
                order.id().value(),
                order.amount(),
                order.currency().name(),
                order.sender().accountId(),
                order.sender().name().value(),
                order.sender().street().value(),
                order.sender().postcode().value(),
                order.sender().town().value(),
                order.sender().country(),
                order.receiver().name().value(),
                order.receiver().bank(),
                order.receiver().accountNumber().value(),
                order.message() == null ? null : order.message().value(),
                payment.status().name(),
                null,
                null,
                0,
                null,
                null,
                null);
    }

    public Payment toPayment() {
        PaymentOrder order = new PaymentOrder(
                new PaymentId(id),
                amount,
                Currency.valueOf(currency),
                new Sender(
                        senderAccountId,
                        new PersonalData(senderName),
                        new PersonalData(senderStreet),
                        new PersonalData(senderPostcode),
                        new PersonalData(senderTown),
                        senderCountry),
                new Receiver(new PersonalData(receiverName), receiverBank, new PersonalData(receiverAccountNumber)),
                message == null ? null : new PersonalData(message));
        return switch (PaymentStatus.valueOf(status)) {
            case PENDING -> new Payment.Pending(order);
            case IN_PROGRESS ->
                new Payment.InProgress(
                        order,
                        new SendCount(
                                sends,
                                Objects.requireNonNull(firstSentAt).toInstant(),
                                Objects.requireNonNull(lastSentAt).toInstant()),
                        Objects.requireNonNull(nextCallAt).toInstant());
            case PAID -> new Payment.Paid(order);
            case NOT_PAID -> new Payment.NotPaid(order, reasonCode);
            case CANCELLED -> new Payment.Cancelled(order, CancelledBy.valueOf(Objects.requireNonNull(cancelledBy)));
        };
    }

    /** Personal details must not reach a log. */
    @Override
    public String toString() {
        return "PaymentRow[" + id + ", " + status + "]";
    }
}
