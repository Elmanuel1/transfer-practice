package com.example.ledgerclient.exception;

/** The ledger could not be read. */
public class LedgerUnavailableException extends RuntimeException {

    public LedgerUnavailableException(Throwable cause) {
        super("The ledger did not answer a read", cause);
    }
}
