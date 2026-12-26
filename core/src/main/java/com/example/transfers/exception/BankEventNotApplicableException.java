package com.example.transfers.exception;

public final class BankEventNotApplicableException extends BankEventRefusedException {

    public BankEventNotApplicableException(String transferId, String state, String eventType) {
        super(transferId, "Transfer %s is %s, so %s can never apply".formatted(transferId, state, eventType), null);
    }
}
