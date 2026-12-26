package com.example.ledgerreader.exception;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

// The value is left out, because it can be a name or an account number at a bank.
/** Tells the caller which field is wrong. */
public final class InvalidReadException extends StatusRuntimeException {

    public enum Field {
        ACCOUNT_ID,
        BEFORE_ID
    }

    public InvalidReadException(Field field) {
        super(Status.INVALID_ARGUMENT.withDescription("The reader does not accept the %s".formatted(field)));
    }
}
