package com.example.transfers.exception;

public class OpenTransactionException extends RuntimeException {

    public OpenTransactionException() {
        super("A transaction is open already, and undoing it could undo what this one reports as saved");
    }
}
