package com.example.ledger.exception;

import java.sql.SQLWarning;

/**
 * The commit came back with a warning, such as when someone cancels the wait for the standby. What it was saving may be saved
 * or not, and a repeat finds out. This instance is still the writer.
 */
public final class CommitNotConfirmedException extends RuntimeException {

    public CommitNotConfirmedException(SQLWarning warning) {
        super("PostgreSQL gave the warning %s with the commit".formatted(warning.getSQLState()), warning);
    }
}
