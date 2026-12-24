package com.example.ledger.exception;

public final class DifferentAmountsException extends WrongRequestException {

    public DifferentAmountsException(String transferId) {
        super("The ledger has this request of transfer %s with other amounts".formatted(transferId));
    }
}
