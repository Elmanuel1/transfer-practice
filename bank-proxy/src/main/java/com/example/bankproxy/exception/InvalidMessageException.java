package com.example.bankproxy.exception;

/** The bank signed a message that we cannot read. The content is left out, because it can have a name or an account number. */
public class InvalidMessageException extends RuntimeException {

    public InvalidMessageException() {
        super("The message of the bank cannot be read, or has no id, payment or code");
    }
}
