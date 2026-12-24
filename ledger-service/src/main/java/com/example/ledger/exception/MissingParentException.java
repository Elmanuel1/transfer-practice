package com.example.ledger.exception;

public class MissingParentException extends RuntimeException {

    public MissingParentException(String transferId, String request) {
        super("Transfer %s has no ledger transaction that fits a %s".formatted(transferId, request));
    }
}
