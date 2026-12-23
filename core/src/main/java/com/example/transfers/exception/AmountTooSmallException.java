package com.example.transfers.exception;

import java.math.BigDecimal;

public class AmountTooSmallException extends RuntimeException {

    public AmountTooSmallException(BigDecimal amount) {
        super("An amount of %s converts to less than one cent".formatted(amount));
    }
}
