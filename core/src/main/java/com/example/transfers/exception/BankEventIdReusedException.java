package com.example.transfers.exception;

import org.jspecify.annotations.Nullable;

public final class BankEventIdReusedException extends BankEventRefusedException {

    public BankEventIdReusedException(String transferId, String bank, String eventId, @Nullable Throwable cause) {
        super(transferId, "%s already used event id %s for something else".formatted(bank, eventId), cause);
    }
}
