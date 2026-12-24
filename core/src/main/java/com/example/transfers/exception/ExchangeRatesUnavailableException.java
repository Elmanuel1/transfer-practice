package com.example.transfers.exception;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Instant;

public class ExchangeRatesUnavailableException extends RuntimeException {

    public ExchangeRatesUnavailableException(Path file, Throwable cause) {
        super("The exchange rates in %s cannot be read".formatted(file), cause);
    }

    public ExchangeRatesUnavailableException(BigDecimal rate) {
        super("%s cannot be used as an exchange rate".formatted(rate));
    }

    public ExchangeRatesUnavailableException(Instant publishedAt) {
        super("An exchange rate from %s is from the future".formatted(publishedAt));
    }

    public ExchangeRatesUnavailableException(String from, String to, Instant publishedAt) {
        super("The exchange rate from %s to %s is too old, it is from %s".formatted(from, to, publishedAt));
    }
}
