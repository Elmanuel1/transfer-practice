package com.example.transfers.exception;

public class SameAccountException extends RuntimeException {

    public SameAccountException(String accountId, String currency) {
        super("Account %s cannot send %s to itself in the same currency".formatted(accountId, currency));
    }
}
