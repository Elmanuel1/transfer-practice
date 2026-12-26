package com.example.transfers.exception;

/**
 * Has no cause on purpose. Spring copies the text and the stack trace of a cause into the message in Kafka, and does not
 * try again after some types of exceptions, such as ClassCastException.
 */
public class NoAnswerException extends RuntimeException {

    public NoAnswerException(String request, String transferId) {
        super(request + " of transfer " + transferId + " has no answer yet");
    }
}
