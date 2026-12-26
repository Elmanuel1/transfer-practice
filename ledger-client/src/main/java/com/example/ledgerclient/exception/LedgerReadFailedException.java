package com.example.ledgerclient.exception;

/** The ledger answered a read with an error, or with something that this app cannot read. A repeat cannot help. */
public class LedgerReadFailedException extends RuntimeException {

    public LedgerReadFailedException(Throwable cause) {
        super("The ledger answered a read with an error, or with something unknown", cause);
    }
}
