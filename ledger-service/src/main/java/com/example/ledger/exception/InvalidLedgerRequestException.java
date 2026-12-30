package com.example.ledger.exception;

public final class InvalidLedgerRequestException extends WrongRequestException {

    // A value in the wrong field can be a name or an account number at a bank, and the error goes to the log.
    public static final String NOT_SHOWN = "not shown";

    private static final int MAX_LOGGED = 100;

    public enum Field {
        REQUEST,
        REQUESTS_TO_CONFIRM,
        CLOSE_IF_MISSING,
        RECEIVER,
        BANK,
        AMOUNT,
        CURRENCY
    }

    /** For a request that breaks a rule in ledger.proto. */
    public InvalidLedgerRequestException(String problem) {
        super("The ledger does not accept the request: %s".formatted(problem));
    }

    public InvalidLedgerRequestException(Field field, String value, Throwable cause) {
        this(field, value);
        initCause(cause);
    }

    // The value comes from outside, so it cannot start a new log line or fill the log.
    public InvalidLedgerRequestException(Field field, String value) {
        super("The ledger does not accept the %s '%s'".formatted(field, value.substring(0, Math.min(value.length(), MAX_LOGGED)).replaceAll("[^ -~]", "?")));
    }
}
