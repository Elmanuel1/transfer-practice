package com.example.bankproxy.models.payment;

/** The id of the transfer. The bank gets it too, and pays only once for it. */
public record PaymentId(String value) {

    @Override
    public String toString() {
        return value;
    }
}
