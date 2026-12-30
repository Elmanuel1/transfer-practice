package com.example.ledger.exception;

public final class InvalidLedgerRequestException extends WrongRequestException {

    // A value in the wrong field can be a name or an account number at a bank, and the error goes to the log.
    public static final String NOT_SHOWN = "not shown";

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

    public InvalidLedgerRequestException(Field field) {
        this(field, NOT_SHOWN);
    }

    // The value comes from outside, so it cannot start a new log line or fill the log.
    public InvalidLedgerRequestException(Field field, String value) {
        super("The ledger does not accept the %s '%s'".formatted(field, value.substring(0, Math.min(value.length(), MAX_LOGGED)).replaceAll("[^ -~]", "?")));
    }
}
