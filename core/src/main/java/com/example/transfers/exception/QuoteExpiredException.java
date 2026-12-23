package com.example.transfers.exception;

public class QuoteExpiredException extends RuntimeException {

    public QuoteExpiredException(String quoteId) {
        super("Quote %s has expired".formatted(quoteId));
    }
}
