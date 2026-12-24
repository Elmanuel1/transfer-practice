package com.example.transfers.clients;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.math.BigDecimal;
import java.time.Instant;

/** The two currencies, the rate, when it was published and when it was fetched, such as USD EUR 0.92 and two times. */
class ExchangeRateFormat implements CacheFormat<ExchangeRate> {

    @Override
    public String write(ExchangeRate rate) {
        return String.join(
                " ",
                rate.from().name(),
                rate.to().name(),
                rate.rate().toPlainString(),
                rate.publishedAt().toString(),
                rate.fetchedAt().toString());
    }

    @Override
    public ExchangeRate read(String text) {
        String[] parts = text.split(" ");
        return new ExchangeRate(
                Currency.valueOf(parts[0]),
                Currency.valueOf(parts[1]),
                new BigDecimal(parts[2]),
                Instant.parse(parts[3]),
                Instant.parse(parts[4]));
    }
}
