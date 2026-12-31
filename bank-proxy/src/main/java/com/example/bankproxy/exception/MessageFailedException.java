package com.example.bankproxy.exception;

/** Says which message of the bank could not be processed. */
public class MessageFailedException extends RuntimeException {

    private final String messageId;

    public MessageFailedException(String messageId, Throwable cause) {
        super("Could not process message %s of the bank".formatted(messageId), cause);
        this.messageId = messageId;
    }

    public String messageId() {
        return messageId;
    }
}
