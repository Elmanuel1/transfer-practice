package com.example.transfers.exception;

public class CurrencyMismatchException extends RuntimeException {

    public CurrencyMismatchException(String accountId, String currency) {
        super("Account %s does not hold %s".formatted(accountId, currency));
    }
}
