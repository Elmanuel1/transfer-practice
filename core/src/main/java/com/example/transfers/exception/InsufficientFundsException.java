package com.example.transfers.exception;

public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(String accountId, String currency) {
        super("Account %s has too little available %s".formatted(accountId, currency));
    }
}
