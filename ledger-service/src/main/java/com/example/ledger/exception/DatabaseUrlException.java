package com.example.ledger.exception;

import java.util.List;

/**
 * The URL of the database cannot be read, or changes settings that the writer needs, such as its time limits. The app does
 * not start. The URL is not in the message, because it can have a password.
 */
public final class DatabaseUrlException extends RuntimeException {

    public DatabaseUrlException() {
        super("The driver cannot read the URL of the database, or finds an @ in a name in it. A password belongs in spring.datasource.password");
    }

    public DatabaseUrlException(List<String> settings) {
        super("Take these out of the URL of the database, because the writer sets them: %s".formatted(settings));
    }
}
