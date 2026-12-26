package com.example.ledger.exception;

public final class InvalidLedgerRequestException extends WrongRequestException {

    private static final int MAX_LOGGED = 100;

    public enum Field {
        PRODUCT,
        CLIENT_ID,
        REQUEST,
        REQUESTS_TO_CONFIRM,
        CLOSE_IF_MISSING,
        SENDER_ACCOUNT_ID,
        RECEIVER,
        RECEIVER_NAME,
        RECEIVER_BANK,
        RECEIVER_ACCOUNT_NUMBER,
        BANK,
        AMOUNT,
        CURRENCY
    }

    // The value comes from outside, so it cannot start a new log line or fill the log.
    public InvalidLedgerRequestException(Field field, String value) {
        super("The ledger does not accept the %s '%s'".formatted(field, value.substring(0, Math.min(value.length(), MAX_LOGGED)).replaceAll("[^ -~]", "?")));
    }
}
