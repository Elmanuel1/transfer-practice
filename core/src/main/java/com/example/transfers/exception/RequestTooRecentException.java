package com.example.transfers.exception;

public class RequestTooRecentException extends RuntimeException {

    public RequestTooRecentException(String transferId) {
        super("Transfer " + transferId + " was just made, and the call that made it may still carry out its request");
    }
}
