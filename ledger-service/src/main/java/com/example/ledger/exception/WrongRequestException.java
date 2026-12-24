package com.example.ledger.exception;

/** The app that sent the request is wrong. The rest of its group is saved without it. */
public abstract sealed class WrongRequestException extends RuntimeException
        permits DifferentAmountsException, InvalidLedgerRequestException, RequestOutOfOrderException, UnknownAccountException {

    WrongRequestException(String message) {
        super(message);
    }
}
