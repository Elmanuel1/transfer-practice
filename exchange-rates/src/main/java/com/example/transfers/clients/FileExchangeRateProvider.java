package com.example.transfers.clients;

import com.example.transfers.config.RateSourceProperties;
import com.example.transfers.exception.ExchangeRatesUnavailableException;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Stands in for a real provider. Each line is a pair and its rate, such as USD.EUR=0.92, published at this moment. */
@Slf4j
@Component
@RequiredArgsConstructor
class FileExchangeRateProvider implements ExchangeRateProvider {

    private final RateSourceProperties source;

    @Override
    public List<ExchangeRate> fetchAll(Instant now) {
        Properties lines = new Properties();
        try (Reader file = Files.newBufferedReader(source.file())) {
            lines.load(file);
        } catch (IOException | IllegalArgumentException exception) {
            throw new ExchangeRatesUnavailableException(source.file(), exception);
        }
        List<ExchangeRate> rates = new ArrayList<>();
        for (String pair : lines.stringPropertyNames()) {
            try {
                rates.add(new ExchangeRate(
                        Currency.valueOf(pair.substring(0, pair.indexOf('.'))),
                        Currency.valueOf(pair.substring(pair.indexOf('.') + 1)),
                        new BigDecimal(lines.getProperty(pair).trim()),
                        now,
                        now));
            } catch (IllegalArgumentException | IndexOutOfBoundsException | ExchangeRatesUnavailableException exception) {
                log.error("The provider sent a rate for {} that cannot be used: {}", pair, lines.getProperty(pair), exception);
            }
        }
        return rates;
    }
}
