package com.example.transfers.exception;

import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** The bank and we disagree on what happened to real money. */
@Getter
public abstract sealed class BankEventRefusedException extends RuntimeException
        permits BankEventIdReusedException, BankEventNotApplicableException {

    private final String transferId;

    BankEventRefusedException(String transferId, String message, @Nullable Throwable cause) {
        super(message, cause);
        this.transferId = transferId;
    }
}
