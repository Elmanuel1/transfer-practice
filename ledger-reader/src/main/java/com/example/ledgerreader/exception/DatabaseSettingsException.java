package com.example.ledgerreader.exception;

/** Stops the start, because slow reads could take all connections. */
public final class DatabaseSettingsException extends RuntimeException {

    public DatabaseSettingsException() {
        super("ledger.reader.posted-reads must be lower than the number of connections");
    }
}
