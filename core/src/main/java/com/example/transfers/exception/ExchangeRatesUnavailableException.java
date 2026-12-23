package com.example.transfers.exception;

import java.math.BigDecimal;
import java.nio.file.Path;

public class ExchangeRatesUnavailableException extends RuntimeException {

    public ExchangeRatesUnavailableException(Path file, Throwable cause) {
        super("The exchange rates in %s cannot be read".formatted(file), cause);
    }

    public ExchangeRatesUnavailableException(BigDecimal rate) {
        super("%s cannot be used as an exchange rate".formatted(rate));
    }
}
