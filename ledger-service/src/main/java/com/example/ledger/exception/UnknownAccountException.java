package com.example.ledger.exception;

public final class UnknownAccountException extends WrongRequestException {

    // Without the ids: a caller can send an account number at a bank in their place.
    public UnknownAccountException(int accounts) {
        super("The ledger does not know %d of the accounts".formatted(accounts));
    }
}
