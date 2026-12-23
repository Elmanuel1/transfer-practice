package com.example.transfers.exception;

public class TransferNotFoundException extends RuntimeException {

    public TransferNotFoundException(String transferId) {
        super("Transfer %s does not exist".formatted(transferId));
    }
}
