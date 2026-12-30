package com.example.bankproxy.exception;

public class DifferentPaymentException extends RuntimeException {

    public DifferentPaymentException(String paymentId) {
        super("Payment %s is saved with another amount, currency or receiver".formatted(paymentId));
    }
}
