package com.example.transfers.exception;

public class TransferFinishedException extends RuntimeException {

    public TransferFinishedException(String transferId, String status) {
        super("Transfer %s is %s, so it cannot be cancelled".formatted(transferId, status));
    }
}
