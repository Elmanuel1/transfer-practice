package com.example.transfers.exception;

public class NoUsableExchangeRateException extends RuntimeException {

    public NoUsableExchangeRateException() {
        super("The provider sent no exchange rate that can be used");
    }
}
