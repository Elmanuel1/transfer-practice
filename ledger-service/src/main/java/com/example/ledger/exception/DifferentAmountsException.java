package com.example.ledger.exception;

public final class DifferentAmountsException extends WrongRequestException {

    public DifferentAmountsException(String payment) {
        super("The ledger has this request of %s with something else in it".formatted(payment));
    }
}
