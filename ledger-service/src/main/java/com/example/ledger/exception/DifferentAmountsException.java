package com.example.ledger.exception;

public class DifferentAmountsException extends RuntimeException {

    public DifferentAmountsException(String transferId) {
        super("The ledger has this step of transfer %s with other amounts".formatted(transferId));
    }
}
