package com.example.ledgerclient.exception;

/** The ledger did not answer a read, or a call to confirm. */
public class LedgerUnavailableException extends RuntimeException {

    public LedgerUnavailableException(Throwable cause) {
        super("The ledger did not answer", cause);
    }
}
