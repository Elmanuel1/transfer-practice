package com.example.transfers.exception;

import java.math.BigDecimal;

public class ReturnDoesNotFitException extends RuntimeException {

    public ReturnDoesNotFitException(String transferId, BigDecimal paid, String paidCurrency, BigDecimal returned, String returnedCurrency) {
        super("Transfer " + transferId + " paid " + paid + " " + paidCurrency + ", but " + returned + " " + returnedCurrency + " came back");
    }
}
