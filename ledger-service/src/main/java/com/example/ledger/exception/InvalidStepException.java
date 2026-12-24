package com.example.ledger.exception;

public class InvalidStepException extends RuntimeException {

    public enum Field {
        TRANSFER_ID,
        TRANSACTIONS,
        TRANSACTION_ID,
        KIND,
        RESOLVES_ID,
        CURRENCY,
        ACCOUNT_ID,
        AMOUNT
    }

    public InvalidStepException(Field field, String value) {
        super("The ledger does not accept the %s '%s'".formatted(field, value));
    }

    public InvalidStepException(String transferId, Throwable cause) {
        super("The ledger tables refuse this step of transfer %s".formatted(transferId), cause);
    }
}
