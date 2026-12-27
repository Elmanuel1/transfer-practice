package com.example.bankproxy.models.message;

import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.Payment;
import org.jspecify.annotations.Nullable;

/** What follows from a message of the bank. */
public sealed interface Reaction {

    record Nothing() implements Reaction {}

    record Follow(Decision decision) implements Reaction {}

    /** The payment is paid, and its money came back. */
    record Return(Payment.Paid payment, @Nullable String reasonCode) implements Reaction {}

    /** Nothing changes, and a person has to look. */
    record CallPerson(String reason) implements Reaction {}

    static Reaction of(Payment before, Decision decision) {
        return decision.payment().equals(before) ? new Nothing() : new Follow(decision);
    }
}
