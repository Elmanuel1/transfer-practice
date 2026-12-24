package com.example.transfers.exception;

public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String idempotencyKey) {
        super("Idempotency key %s was already used with another body".formatted(idempotencyKey));
    }
}
