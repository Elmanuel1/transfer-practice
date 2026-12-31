package com.example.bankproxy.models.payment;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** What we do about a payment after the bank said something about it. */
public sealed interface Decision {

    /** The bank repeats what is saved already. */
    record NoChange() implements Decision {}

    /** What the bank says does not fit what is saved. So nothing changes, and a person has to look. */
    record ManualReview(String reason) implements Decision {}

    /**
     * The bank paid, and the money came back later. The payment stays paid.
     *
     * @param saveFirst what makes the payment paid, in this order. Empty when it is paid already
     */
    record RecordReturnedMoney(List<PaymentUpdate> saveFirst, @Nullable String reasonCode) implements Decision {}

    /** Saves the payment as it is from now on. */
    sealed interface PaymentUpdate extends Decision {

        Payment payment();
    }

    /** The bank paid it, did not pay it, or cancelled it. */
    record RecordResult(Payment.Final payment) implements PaymentUpdate {}

    /** The bank does not have it, so it gets it once more with the same id. */
    record SendAgain(Payment.InProgress payment) implements PaymentUpdate {}

    /**
     * There is no result yet, so the bank is asked again.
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
