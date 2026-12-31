package com.example.bankproxy.models.payment;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** Says what is done about a payment after the bank said something about it. */
public sealed interface Decision {

    /** Changes nothing, because the message repeats what is saved, comes too late, or says nothing that can be used. */
    record NoChange() implements Decision {}

    /** Changes nothing and calls a person, because what the bank says does not fit what is saved. */
    record ManualReview(String reason) implements Decision {}

    /**
     * Records that the money of a payment came back, and the payment stays paid.
     *
     * @param updatesToPaid what makes the payment paid, in this order. Empty when it is paid already
     */
    record RecordReturnedMoney(List<PaymentUpdate> updatesToPaid, @Nullable String reasonCode) implements Decision {}

    /** Saves the payment as it is from now on. */
    sealed interface PaymentUpdate extends Decision {

        Payment payment();
    }

    /** Saves that the payment is paid, not paid or cancelled. */
    record RecordResult(Payment.Final payment) implements PaymentUpdate {}

    /** Sends the payment once more with the same id, because the bank does not have it. */
    record SendAgain(Payment.InProgress payment) implements PaymentUpdate {}

    /**
     * Asks the bank again, because there is no result yet.
     *
     * @param reviewReason why a person has to look too. Null when nobody has to
     */
    record KeepOpen(Payment.Open payment, @Nullable String reviewReason) implements PaymentUpdate {

        public KeepOpen(Payment.Open payment) {
            this(payment, null);
        }

        public static KeepOpen neverSent(Payment.InProgress found) {
            return new KeepOpen(found, "is at the bank, and was never sent");
        }
    }
}
