package com.example.ledger.exception;

import java.util.List;

/** The URL of the database changes settings that the writer needs, such as its time limits. The app does not start. */
public final class DatabaseUrlException extends RuntimeException {

    public DatabaseUrlException(List<String> settings) {
        super("Take these out of the URL of the database, because the writer sets them: %s".formatted(settings));
    }
}
