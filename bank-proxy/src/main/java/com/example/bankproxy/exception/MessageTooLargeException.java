package com.example.bankproxy.exception;

public class MessageTooLargeException extends RuntimeException {

    public MessageTooLargeException(int limit) {
        super("The message has more than %s bytes".formatted(limit));
    }
}
