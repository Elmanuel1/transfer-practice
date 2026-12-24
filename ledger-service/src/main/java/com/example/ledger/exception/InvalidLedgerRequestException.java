package com.example.ledger.exception;

public class InvalidLedgerRequestException extends RuntimeException {

    private static final int MAX_LOGGED = 100;

    public enum Field {
        TRANSFER_ID,
        TRANSACTIONS,
        TRANSACTION_ID,
        ENTRIES,
        KIND,
        PARENT_LEDGER_TRANSACTION_ID,
        CURRENCY,
        ACCOUNT_ID,
        AMOUNT
    }

    // The value comes from outside, so it cannot start a new log line or fill the log.
    public InvalidLedgerRequestException(Field field, String value) {
        super("The ledger does not accept the %s '%s'".formatted(field, value.substring(0, Math.min(value.length(), MAX_LOGGED)).replaceAll("[^ -~]", "?")));
    }

    public InvalidLedgerRequestException(String transferId, Throwable cause) {
        super("The ledger tables refuse this request of transfer %s".formatted(transferId), cause);
    }
}
