package com.example.bankproxy.models.message;

import com.example.bankproxy.models.payment.Decision;
import com.example.bankproxy.models.payment.Payment;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What follows from a message of the bank. */
public sealed interface Reaction {

    record Nothing() implements Reaction {}

    record Follow(Decision decision) implements Reaction {}

    /**
     * The money came back, so the payment was paid.
     *
     * @param decisions what makes it paid, in this order. Empty when it is paid already
     */
    record Return(List<Decision> decisions, @Nullable String reasonCode) implements Reaction {}

    /** Nothing changes, and a person has to look. */
    record CallPerson(String reason) implements Reaction {}

    static Reaction of(Payment before, Decision decision) {
        return decision.payment().equals(before) ? new Nothing() : new Follow(decision);
    }
}
