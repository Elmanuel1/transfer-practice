package com.example.ledger.exception;

/** This copy is not the writer any more. What it was saving may be saved or not, and a repeat finds out. */
public final class WriterLockLostException extends RuntimeException {

    public enum Reason {
        CONNECTION_LOST,
        ANOTHER_CONNECTION_HAS_THE_LOCK,
        /** Such as when someone cancels the wait for the copy of the database. */
        COMMIT_WITH_A_WARNING
    }

    public WriterLockLostException(Reason reason) {
        super("Not the writer any more: %s".formatted(reason));
    }
}
