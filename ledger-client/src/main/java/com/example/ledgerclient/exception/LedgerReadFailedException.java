package com.example.ledgerclient.exception;

/** The ledger answered a read with an error, such as for a wrong id. A repeat cannot help. */
public class LedgerReadFailedException extends RuntimeException {

    public LedgerReadFailedException(Throwable cause) {
        super("The ledger answered a read with an error", cause);
    }
}
