package com.example.ledgerreader.exception;

import lombok.RequiredArgsConstructor;

/** Stops the start without showing the URL of the database, because it can have a password. */
public final class DatabaseSettingsException extends RuntimeException {

    @RequiredArgsConstructor
    public enum Problem {
        UNREADABLE_URL("The driver cannot read the URL of the database, or finds an @ in a name in it. A password belongs in spring.datasource.password"),
        URL_CHANGES_SETTINGS("The URL of the database changes settings that the reader sets, such as its time limits"),
        TOO_MANY_POSTED_READS("ledger.reader.posted-reads must be lower than the number of connections");

        private final String text;
    }

    public DatabaseSettingsException(Problem problem) {
        super(problem.text);
    }
}
