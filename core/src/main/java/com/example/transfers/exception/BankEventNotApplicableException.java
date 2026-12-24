package com.example.transfers.exception;

public class BankEventNotApplicableException extends RuntimeException {

    public BankEventNotApplicableException(String transferId, String state, String eventType) {
        super("Transfer %s is %s, so %s can never apply".formatted(transferId, state, eventType));
    }
}
