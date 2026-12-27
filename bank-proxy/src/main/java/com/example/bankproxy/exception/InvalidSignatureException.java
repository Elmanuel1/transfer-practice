package com.example.bankproxy.exception;

/** A message that the bank did not sign, or signed too long ago. */
public class InvalidSignatureException extends RuntimeException {

    public InvalidSignatureException() {
        super("The message has no valid signature");
    }
}
