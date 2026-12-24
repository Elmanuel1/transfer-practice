package com.example.ledger.exception;

/** Fails the call, because a repeat reads the transfer as it is now. */
public class TransferChangedException extends RuntimeException {

    public TransferChangedException(String transferId) {
        super("Transfer %s changed before its customers were locked".formatted(transferId));
    }
}
