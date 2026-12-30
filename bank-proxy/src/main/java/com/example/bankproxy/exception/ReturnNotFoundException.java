package com.example.bankproxy.exception;

public class ReturnNotFoundException extends RuntimeException {

    public ReturnNotFoundException(String paymentId) {
        super("The money of payment %s did not come back".formatted(paymentId));
    }
}
