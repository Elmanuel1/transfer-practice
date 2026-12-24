package com.example.transfers.exception;

public class BankEventIdReusedException extends RuntimeException {

    public BankEventIdReusedException(String bank, String eventId) {
        super("%s already used event id %s for something else".formatted(bank, eventId));
    }
}
