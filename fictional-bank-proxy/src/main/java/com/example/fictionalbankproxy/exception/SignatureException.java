package com.example.fictionalbankproxy.exception;

public class SignatureException extends RuntimeException {

    public SignatureException(Throwable cause) {
        super("A request to the bank could not be signed", cause);
    }
}
