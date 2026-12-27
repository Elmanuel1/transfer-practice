package com.example.bankproxy.models.payment;

import java.time.Instant;

/**
 * A payment that no other instance calls the bank for until the claim runs out. Every claim of a payment has another end, so an
 * answer that comes after the next claim is recognised as old.
 */
public record ClaimedPayment<P extends Payment.Open>(P payment, Instant claimedAt, Instant claimedUntil) {

    public PaymentId id() {
        return payment.order().id();
    }
}
