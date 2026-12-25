package com.example.ledger.exception;

/** A repeat of the request cannot help. The rest of its batch is saved without it. */
public abstract sealed class WrongRequestException extends RuntimeException
        permits DifferentAmountsException, InvalidLedgerRequestException, RequestFailedException, RequestOutOfOrderException, UnknownAccountException {

    WrongRequestException(String message) {
        super(message);
    }
}
