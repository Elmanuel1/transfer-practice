package com.example.transfers.exception;

import java.math.BigDecimal;

public class TooManyDecimalsException extends RuntimeException {

    public TooManyDecimalsException(String currency, int decimals, BigDecimal amount) {
        super("%s has %d decimals, so %s is not an amount".formatted(currency, decimals, amount.toPlainString()));
    }
}
