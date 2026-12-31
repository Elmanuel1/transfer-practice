package com.example.bankproxy.models.payment;

import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** A payment as the table stores it: one flat row for every state. */
public record PaymentRow(
        String id,
        BigDecimal amount,
        String currency,
        @Nullable String senderAccountId,
        @Nullable String senderName,
        @Nullable String senderStreet,
        @Nullable String senderPostcode,
        @Nullable String senderTown,
        @Nullable String senderCountry,
        @Nullable String receiverName,
        @Nullable String receiverBank,
        @Nullable String receiverAccountNumber,
        @Nullable String message,
        String status,
        @Nullable String reasonCode,
        @Nullable String cancelledBy,
        int sends,
        @Nullable OffsetDateTime firstSentAt,
        @Nullable OffsetDateTime lastSentAt,
        @Nullable String nextCall,
        @Nullable OffsetDateTime nextCallAt,
        @Nullable OffsetDateTime claimedUntil) {

    // For a payment that was not sent, the caller says when it is due: the clock of the database decides.
    /** Returns the row of a payment, without a claim when it has a result. */
    public static PaymentRow from(Payment payment, @Nullable Instant claimedUntil) {
        PaymentOrder order = payment.order();
        PaymentInstruction instruction = order.instruction();
        Sender sender = get(instruction, PaymentInstruction::sender);
        Receiver receiver = get(instruction, PaymentInstruction::receiver);
        SendCount count = payment instanceof Payment.InProgress inProgress ? inProgress.count() : null;
        NextCall next = payment instanceof Payment.Open open ? open.nextCall() : null;
        return new PaymentRow(
                order.id().value(),
                order.amount(),
                order.currency().name(),
                get(sender, Sender::accountId),
                get(sender, person -> person.name().value()),
                get(sender, person -> person.street().value()),
                get(sender, person -> person.postcode().value()),
                get(sender, person -> person.town().value()),
                get(sender, Sender::country),
                get(receiver, person -> person.name().value()),
                get(receiver, Receiver::bank),
                get(receiver, person -> person.accountNumber().value()),
                get(get(instruction, PaymentInstruction::message), PersonalData::value),
                payment.status().name(),
                payment instanceof Payment.NotPaid notPaid ? notPaid.reasonCode() : null,
                payment instanceof Payment.Cancelled cancelled ? cancelled.cancelledBy().name() : null,
                count == null ? 0 : count.sends(),
                get(count, sent -> sent.firstAt().atOffset(ZoneOffset.UTC)),
                get(count, sent -> sent.lastAt().atOffset(ZoneOffset.UTC)),
                get(next, call -> call.kind().name()),
                get(next, call -> call.at().atOffset(ZoneOffset.UTC)),
                next == null ? null : get(claimedUntil, until -> until.atOffset(ZoneOffset.UTC)));
    }

    private static <T, R> @Nullable R get(@Nullable T from, Function<T, @Nullable R> part) {
        return from == null ? null : part.apply(from);
    }

    public Payment toPayment(@Nullable CancellationRequest cancellation) {
        // The table has all of these people or none.
        PaymentInstruction instruction = receiverName == null
                ? null
                : new PaymentInstruction(
                        new Sender(
                                Objects.requireNonNull(senderAccountId),
                                new PersonalData(Objects.requireNonNull(senderName)),
                                new PersonalData(Objects.requireNonNull(senderStreet)),
                                new PersonalData(Objects.requireNonNull(senderPostcode)),
                                new PersonalData(Objects.requireNonNull(senderTown)),
                                Objects.requireNonNull(senderCountry)),
                        new Receiver(
                                new PersonalData(receiverName),
                                Objects.requireNonNull(receiverBank),
                                new PersonalData(Objects.requireNonNull(receiverAccountNumber))),
                        get(message, PersonalData::new));
        PaymentOrder order = new PaymentOrder(new PaymentId(id), amount, Currency.valueOf(currency), instruction);
        return switch (PaymentStatus.valueOf(status)) {
            case PENDING ->
                cancellation == null ? new Payment.Pending(order) : new StoppedPayment(order, cancellation, toNextCall());
            case IN_PROGRESS ->
                new Payment.InProgress(
                        order,
                        new SendCount(
                                sends,
                                Objects.requireNonNull(firstSentAt).toInstant(),
                                Objects.requireNonNull(lastSentAt).toInstant()),
                        cancellation,
                        toNextCall());
            case PAID -> new Payment.Paid(order, cancellation);
            case NOT_PAID, FAILED -> new Payment.NotPaid(order, reasonCode, cancellation);
            case CANCELLED ->
                new Payment.Cancelled(order, CancelledBy.valueOf(Objects.requireNonNull(cancelledBy)), cancellation);
        };
    }

    public @Nullable Instant toClaimedUntil() {
        return get(claimedUntil, OffsetDateTime::toInstant);
    }

    private NextCall toNextCall() {
        return new NextCall(
                NextCall.Kind.valueOf(Objects.requireNonNull(nextCall)),
                Objects.requireNonNull(nextCallAt).toInstant());
    }

    /** Personal details must not reach a log. */
    @Override
    public String toString() {
        return "PaymentRow[" + id + ", " + status + "]";
    }
}
