package com.example.bankclient.models.payment;

import org.jspecify.annotations.Nullable;

/** What the proxy of a bank said about a payment. */
public sealed interface PaymentAnswer {

    /** The proxy has it, and did not try to send it to the bank. */
    record Pending() implements PaymentAnswer {}

    /** The proxy sent it, or tried to, and does not know the end. The flag says that the bank refused to cancel it. */
    record InProgress(boolean cancellationRejected) implements PaymentAnswer {}

    /** The bank paid it. */
    record Paid() implements PaymentAnswer {}

    /** The bank will not pay it. The reason is an ISO 20022 code, when the bank gave one. */
    record NotPaid(@Nullable String reasonCode) implements PaymentAnswer {}

    /** It never reached the bank, or the bank stopped it. Null when only a newer proxy knows where that came from. */
    record Cancelled(@Nullable CancelledBy cancelledBy) implements PaymentAnswer {

        /** ISO 20022: no answer in time, no bank to be reached, or an unknown end. A customer who cancels needs no reason. */
        public @Nullable String reasonCode() {
            return switch (cancelledBy) {
                case TIME_LIMIT -> "AB03";
                case BANK_UNAVAILABLE -> "AB07";
                case NOT_FOUND -> "AB06";
                case CUSTOMER -> null;
                case null -> null;
            };
        }
    }

    /** Only when the proxy is asked to find it: it does not have the payment. */
    record Missing() implements PaymentAnswer {}

    /** The call is wrong, such as another amount for the same payment. Nothing changed, and a person has to look at it. */
    record Error(String reason) implements PaymentAnswer {}

    /** Nobody knows whether the proxy has it now. The same call can be made again. */
    record NoAnswer(String cause) implements PaymentAnswer {}
}
