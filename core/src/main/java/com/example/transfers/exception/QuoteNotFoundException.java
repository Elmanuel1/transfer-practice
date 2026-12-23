package com.example.transfers.exception;

public class QuoteNotFoundException extends RuntimeException {

    public QuoteNotFoundException(String quoteId) {
        super("Quote %s does not exist".formatted(quoteId));
    }
}
