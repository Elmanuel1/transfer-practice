package com.example.ledger.exception;

/** Another connection has the lock, so this instance is not the writer any more. Nothing of the batch is saved. */
public final class WriterLockLostException extends RuntimeException {

    public WriterLockLostException() {
        super("Not the writer any more: another connection has the lock");
    }

    public WriterLockLostException(RuntimeException cause) {
        super("Not the writer any more: another connection has the lock", cause);
    }
}
