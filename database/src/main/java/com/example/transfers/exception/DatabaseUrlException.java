package com.example.transfers.exception;

import lombok.RequiredArgsConstructor;

/** Stops the start without showing the URL of the database, because it can have a password. */
public final class DatabaseUrlException extends RuntimeException {

    @RequiredArgsConstructor
    public enum Problem {
        UNREADABLE("The driver cannot read the URL of the database, or finds an @ in a name in it. A password belongs in spring.datasource.password"),
        CHANGES_SETTINGS("The URL of the database changes settings that the app sets, such as its time limits");

        private final String text;
    }

    public DatabaseUrlException(Problem problem) {
        super(problem.text);
    }
}
