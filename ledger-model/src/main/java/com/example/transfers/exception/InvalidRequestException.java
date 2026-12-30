package com.example.transfers.exception;

public class InvalidRequestException extends RuntimeException {

    public InvalidRequestException(String problem) {
        super("The request is not valid: %s".formatted(problem));
    }
}
