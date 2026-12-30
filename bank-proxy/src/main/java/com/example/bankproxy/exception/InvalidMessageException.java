package com.example.bankproxy.exception;

/** The bank signed a message that we cannot read. The content is left out, because it can have a name or an account number. */
public class InvalidMessageException extends RuntimeException {

    private static final String MESSAGE = "The message of the bank cannot be read, or has no id, payment or code";

    public InvalidMessageException() {
        super(MESSAGE);
    }

    /** Keeps the cause, whose text can quote the bank and so must not reach a log. */
    public InvalidMessageException(RuntimeException cause) {
        super(MESSAGE, cause);
    }
}
