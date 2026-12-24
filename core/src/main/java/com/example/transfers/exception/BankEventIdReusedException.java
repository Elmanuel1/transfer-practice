package com.example.transfers.exception;

import org.jspecify.annotations.Nullable;

public class BankEventIdReusedException extends RuntimeException {

    public BankEventIdReusedException(String bank, String eventId, @Nullable Throwable cause) {
        super("%s already used event id %s for something else".formatted(bank, eventId), cause);
    }
}
