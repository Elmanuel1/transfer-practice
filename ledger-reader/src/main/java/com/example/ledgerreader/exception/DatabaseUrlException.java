package com.example.ledgerreader.exception;

/** Stops the start without showing the URL, because it has a password. */
public final class DatabaseUrlException extends RuntimeException {

    public DatabaseUrlException() {
        super("The database URL has a user or a password before the server. Set SPRING_DATASOURCE_USERNAME and SPRING_DATASOURCE_PASSWORD");
    }
}
