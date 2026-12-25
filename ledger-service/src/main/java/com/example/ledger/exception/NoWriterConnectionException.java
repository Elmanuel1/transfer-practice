package com.example.ledger.exception;

import java.sql.SQLException;

public final class NoWriterConnectionException extends SQLException {

    public NoWriterConnectionException() {
        super("The database is only open while this instance is the writer, or asks for the lock");
    }
}
