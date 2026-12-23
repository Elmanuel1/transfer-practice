package com.example.transfers.exception;

import java.math.BigDecimal;

public class AmountTooSmallException extends RuntimeException {

    public AmountTooSmallException(BigDecimal amount, String currency) {
        super("An amount of %s converts to less than the smallest amount of %s".formatted(amount, currency));
    }
}
