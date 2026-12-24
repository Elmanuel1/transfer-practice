package com.example.transfers.repositories.quote;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.QuoteNotFoundException;
import com.example.transfers.exception.RequestInProgressException;
import com.example.transfers.models.quote.Quote;
import com.example.transfers.models.quote.QuoteRow;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class QuoteRepositoryImpl implements QuoteRepository {

    private static final String SELECT =
            """
            SELECT id, idempotency_key, account_id, amount, currency, receiver_account_id, receiver_name,
                   receiver_account_number, receiver_bank, received_currency, payment_date,
                   max_rate_change_percent, message, omitted_fields, bank, fee, exchange_rate, received_amount, expires_at
            FROM quotes
            """;

    private static final String SELECT_BY_ID = SELECT + "WHERE id = :id";

    private final JdbcClient jdbc;

    @Override
    public Quote findById(String id) {
        return findOne(SELECT_BY_ID, id);
    }

    @Override
    public Quote findByIdForUpdate(DbTransaction tx, String id) {
        return findOne(SELECT_BY_ID + " FOR UPDATE", id);
    }

    @Override
    public Optional<Quote> findByAccountIdAndIdempotencyKey(String accountId, String idempotencyKey) {
        return jdbc.sql(SELECT + "WHERE account_id = :accountId AND idempotency_key = :key")
                .param("accountId", accountId)
                .param("key", idempotencyKey)
                .query(QuoteRow.class)
                .optional()
                .map(QuoteRow::toQuote);
    }

    @Override
    public void insert(Quote quote) {
        try {
            jdbc.sql(
                            """
                            INSERT INTO quotes (id, idempotency_key, account_id, amount, currency, receiver_account_id,
                                                receiver_name, receiver_account_number, receiver_bank, received_currency,
                                                payment_date, max_rate_change_percent, message, omitted_fields, bank, fee,
                                                exchange_rate, received_amount, expires_at)
                            VALUES (:id, :idempotencyKey, :accountId, :amount, :currency, :receiverAccountId,
                                    :receiverName, :receiverAccountNumber, :receiverBank, :receivedCurrency,
                                    :paymentDate, :maxRateChangePercent, :message, :omittedFields, :bank, :fee,
                                    :exchangeRate, :receivedAmount, :expiresAt)
                            """)
                    .paramSource(QuoteRow.from(quote))
                    .update();
        } catch (DuplicateKeyException exception) {
            // A copy was saved after the caller looked for the key. When this one is sent again, the look finds it.
            throw new RequestInProgressException(quote.idempotencyKey(), exception);
        }
    }

    private Quote findOne(String sql, String id) {
        return jdbc.sql(sql)
                .param("id", id)
                .query(QuoteRow.class)
                .optional()
                .map(QuoteRow::toQuote)
                .orElseThrow(() -> new QuoteNotFoundException(id));
    }
}
