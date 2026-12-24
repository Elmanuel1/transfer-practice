package com.example.ledger.exception;

import java.sql.SQLWarning;

/** This instance is not the writer any more. What it was saving may be saved or not, and a repeat finds out. */
public final class WriterLockLostException extends RuntimeException {

    public enum Reason {
        ANOTHER_CONNECTION_HAS_THE_LOCK,
        /** Someone cancelled the wait for the standby, so the main database has what was saved, and the standby may not. */
        MAYBE_NOT_ON_THE_STANDBY,
        UNKNOWN_COMMIT_WARNING
    }

    public WriterLockLostException(Reason reason) {
        super("Not the writer any more: %s".formatted(reason));
    }

    public WriterLockLostException(Reason reason, SQLWarning warning) {
        super("Not the writer any more: %s".formatted(reason), warning);
    }
}
