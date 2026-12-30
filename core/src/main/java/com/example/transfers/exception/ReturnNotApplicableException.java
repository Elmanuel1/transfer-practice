package com.example.transfers.exception;

/** The bank and we disagree on what happened to real money. */
public class ReturnNotApplicableException extends RuntimeException {

    public ReturnNotApplicableException(String transferId, String status) {
        super("Transfer " + transferId + " is " + status + ", so its money cannot come back from the bank");
    }
}
