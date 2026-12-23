package com.example.transfers.repositories.exchangerate;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.exchangerate.ExchangeRate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ExchangeRateRepositoryImpl implements ExchangeRateRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch;

    @Override
    public Optional<ExchangeRate> findNewest(Currency from, Currency to) {
        return jdbc.sql(
                        """
                        SELECT rate, published_at, fetched_at
                        FROM exchange_rates
                        WHERE from_currency = :from AND to_currency = :to
                        ORDER BY published_at DESC, id DESC
                        LIMIT 1
                        """)
                .param("from", from.name())
                .param("to", to.name())
                .query((row, rowNumber) -> new ExchangeRate(
                        from,
                        to,
                        row.getBigDecimal("rate"),
                        row.getObject("published_at", OffsetDateTime.class).toInstant(),
                        row.getObject("fetched_at", OffsetDateTime.class).toInstant()))
                .optional();
    }

    @Override
    public void insertAll(List<ExchangeRate> rates) {
        batch.batchUpdate(
                "INSERT INTO exchange_rates (from_currency, to_currency, rate, published_at, fetched_at)"
                        + " VALUES (?, ?, ?, ?, ?)",
                rates.stream()
                        .map(rate -> new Object[] {
                            rate.from().name(),
                            rate.to().name(),
                            rate.rate(),
                            rate.publishedAt().atOffset(ZoneOffset.UTC),
                            rate.fetchedAt().atOffset(ZoneOffset.UTC)
                        })
                        .toList());
    }
}
