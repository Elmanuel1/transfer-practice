package com.example.transfers.exception;

public class MissingExchangeRateException extends RuntimeException {

    public MissingExchangeRateException(String from, String to) {
        super("There is no exchange rate from %s to %s".formatted(from, to));
    }
}
