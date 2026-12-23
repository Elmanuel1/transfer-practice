package com.example.transfers.clients;

import com.example.transfers.config.ExchangeRateProperties;
import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.exception.MissingExchangeRateException;
import com.example.transfers.models.currency.Currency;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.util.Properties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Stands in for a rate provider: reads the file again for every rate. */
@Component
@RequiredArgsConstructor
class FileExchangeRateClient implements ExchangeRateClient {

    private static final int MAX_DECIMALS = 18;

    // No real pair comes near it. Below it, the largest amount still converts to one that the tables can store.
    private static final BigDecimal TOO_HIGH = BigDecimal.valueOf(1_000_000);

    private final ExchangeRateProperties properties;

    @Override
    public BigDecimal findExchangeRate(Currency from, Currency to) {
        Properties rates = new Properties();
        try (Reader file = Files.newBufferedReader(properties.file())) {
            rates.load(file);
        } catch (IOException | IllegalArgumentException exception) {
            throw new ExchangeRatesUnavailableException(properties.file(), exception);
        }
        String rate = rates.getProperty(from + "." + to);
        if (rate == null) {
            throw new MissingExchangeRateException(from.name(), to.name());
        }
        try {
            BigDecimal found = new BigDecimal(rate.trim());
            if (found.signum() <= 0
                    || found.compareTo(TOO_HIGH) >= 0
                    || found.stripTrailingZeros().scale() > MAX_DECIMALS) {
                throw new ExchangeRatesUnavailableException(found);
            }
            return found;
        } catch (NumberFormatException exception) {
            throw new ExchangeRatesUnavailableException(properties.file(), exception);
        }
    }
}
