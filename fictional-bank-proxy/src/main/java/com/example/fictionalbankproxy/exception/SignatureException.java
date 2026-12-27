package com.example.fictionalbankproxy.exception;

public class SignatureException extends RuntimeException {

    public SignatureException(Throwable cause) {
        super("The signature of a request or a message could not be made", cause);
    }
}
