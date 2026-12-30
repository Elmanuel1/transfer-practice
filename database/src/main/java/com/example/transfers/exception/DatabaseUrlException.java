package com.example.transfers.exception;

import java.util.List;

/** Stops the start without showing the URL of the database, because it can have a password. */
public final class DatabaseUrlException extends RuntimeException {

    public DatabaseUrlException() {
        super("The driver cannot read the URL of the database, or finds an @ in a name in it. A password belongs in spring.datasource.password");
    }

    public DatabaseUrlException(List<String> settings) {
        super("Take these out of the URL of the database, because the app sets them: %s".formatted(settings));
    }
}
