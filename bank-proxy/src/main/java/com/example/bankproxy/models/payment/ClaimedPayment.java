package com.example.bankproxy.models.payment;

import java.time.Instant;

/**
 * A payment that one instance works on. Until the claim runs out, no other instance calls the bank for it. Every claim of a
 * payment has another end, so an answer that comes after the next claim is recognised as old.
 */
public record ClaimedPayment(Payment.InProgress payment, Instant claimedAt, Instant claimedUntil) {

    public PaymentId id() {
        return payment.order().id();
    }
}
