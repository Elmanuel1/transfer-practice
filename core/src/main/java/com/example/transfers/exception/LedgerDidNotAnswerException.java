package com.example.transfers.exception;

/** The money may have moved or not. The same request can be sent again. */
public class LedgerDidNotAnswerException extends RuntimeException {

    public LedgerDidNotAnswerException(String transferId, String cause) {
        super("The ledger did not answer the request of transfer " + transferId + ": " + cause);
    }
}
