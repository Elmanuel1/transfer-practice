package com.example.transfers.exception;

import lombok.Getter;

/** The bank reports on a transfer that we have not asked it to send yet. The same event counts once we have. */
@Getter
public final class BankEventTooEarlyException extends RuntimeException {

    private final String transferId;

    public BankEventTooEarlyException(String transferId, String eventType) {
        super("Transfer %s was not sent to the bank yet, so %s cannot apply now".formatted(transferId, eventType));
        this.transferId = transferId;
    }
}
