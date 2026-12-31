package com.example.bankproxy.exception;

/** Says that the bank signed a message that we cannot read, and its cause can quote that message. */
public class InvalidMessageException extends RuntimeException {

    private static final String MESSAGE = "The message of the bank cannot be read, or has no id, payment or code";

    public InvalidMessageException() {
        super(MESSAGE);
    }

    public InvalidMessageException(RuntimeException cause) {
        super(MESSAGE, cause);
    }
}
