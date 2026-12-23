package com.example.transfers.exception;

public class RequestInProgressException extends RuntimeException {

    public RequestInProgressException(String idempotencyKey, Throwable cause) {
        super("A request with idempotency key %s is being handled, send it again".formatted(idempotencyKey), cause);
    }
}
