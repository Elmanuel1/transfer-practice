package com.example.bankproxy.exception;

/** The bank signed a message that we cannot read. The cause can quote it, with a name or an account number. */
public class InvalidMessageException extends RuntimeException {

    private static final String MESSAGE = "The message of the bank cannot be read, or has no id, payment or code";

    public InvalidMessageException() {
        super(MESSAGE);
    }

    public InvalidMessageException(RuntimeException cause) {
        super(MESSAGE, cause);
    }
}
