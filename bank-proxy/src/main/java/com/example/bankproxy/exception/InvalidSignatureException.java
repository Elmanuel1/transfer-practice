package com.example.bankproxy.exception;

/** A message that the bank did not sign, or signed with a time that is wrong or too long ago. */
public class InvalidSignatureException extends RuntimeException {

    public InvalidSignatureException() {
        super("The message has no valid signature");
    }
}
