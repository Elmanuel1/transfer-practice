package com.example.transfers.repositories.transfer;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.TransferNotFoundException;
import com.example.transfers.models.quote.QuoteRow;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferRow;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SimplePropertyRowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class TransferRepositoryImpl implements TransferRepository {

    // Always read together with its quote: a transfer has no meaning without it.
    private static final String SELECT =
            """
            SELECT q.*, t.id AS transfer_id, t.quote_id, t.status, t.return_received, t.reason_code,
                   t.exchange_rate AS used_exchange_rate, t.received_amount AS paid_amount,
                   t.waiting_for, t.waiting_since
            FROM transfers t
            JOIN quotes q ON q.id = t.quote_id
            """;

    private static final String SELECT_BY_ID = SELECT + "WHERE t.id = :id";

    private static final RowMapper<QuoteRow> QUOTE = new SimplePropertyRowMapper<>(QuoteRow.class);
    private static final RowMapper<TransferRow> TRANSFER = new SimplePropertyRowMapper<>(TransferRow.class);

    private final JdbcClient jdbc;

    @Override
    public Transfer findById(String id) {
        return findOne(SELECT_BY_ID, id);
    }

    @Override
    public Transfer findByIdForUpdate(DbTransaction tx, String id) {
        return findOne(SELECT_BY_ID + " FOR UPDATE", id);
    }

    @Override
    public Optional<Transfer> findByQuoteId(String quoteId) {
        return findOptional(SELECT + "WHERE t.quote_id = :id", quoteId);
    }

    @Override
    public void insert(DbTransaction tx, Transfer transfer) {
        jdbc.sql(
                        """
                        INSERT INTO transfers (id, quote_id, status, return_received, reason_code, exchange_rate,
                                               received_amount, waiting_for, waiting_since)
                        VALUES (:transferId, :quoteId, :status, :returnReceived, :reasonCode, :usedExchangeRate,
                                :paidAmount, :waitingFor, :waitingSince)
                        """)
                .paramSource(TransferRow.from(transfer))
                .update();
    }

    @Override
    public void update(DbTransaction tx, Transfer transfer) {
        jdbc.sql(
                        """
                        UPDATE transfers
                        SET status = :status, return_received = :returnReceived, reason_code = :reasonCode,
                            exchange_rate = :usedExchangeRate, received_amount = :paidAmount,
                            waiting_for = :waitingFor, waiting_since = :waitingSince
                        WHERE id = :transferId
                        """)
                .paramSource(TransferRow.from(transfer))
                .update();
    }

    @Override
    public List<String> findDueIds(LocalDate day) {
        return jdbc.sql(
                        """
                        SELECT t.id FROM transfers t
                        JOIN quotes q ON q.id = t.quote_id
                        WHERE t.status = 'SCHEDULED' AND t.waiting_for IS NULL AND q.payment_date <= :day
                        ORDER BY q.payment_date, t.id
                        """)
                .param("day", day)
                .query((row, rowNumber) -> row.getString("id"))
                .list();
    }

    @Override
    public Optional<Instant> findOldestWaitingSince(LedgerRequest request) {
        return jdbc.sql(
                        """
                        SELECT waiting_since FROM transfers
                        WHERE waiting_for = :request
                        ORDER BY waiting_since
                        LIMIT 1
                        """)
                .param("request", request.name())
                .query((row, rowNumber) ->
                        row.getObject("waiting_since", OffsetDateTime.class).toInstant())
                .optional();
    }

    @Override
    public Optional<LocalDate> findOldestDueDate(LocalDate day) {
        return jdbc.sql(
                        """
                        SELECT q.payment_date FROM transfers t
                        JOIN quotes q ON q.id = t.quote_id
                        WHERE t.status = 'SCHEDULED' AND t.waiting_for IS NULL AND q.payment_date <= :day
                        ORDER BY q.payment_date
                        LIMIT 1
                        """)
                .param("day", day)
                .query((row, rowNumber) -> row.getObject("payment_date", LocalDate.class))
                .optional();
    }

    @Override
    public Optional<Instant> findOldestAtBankSince() {
        return jdbc.sql(
                        """
                        SELECT GREATEST(q.expires_at, q.payment_date::TIMESTAMP AT TIME ZONE 'UTC') AS sent_by FROM transfers t
                        JOIN quotes q ON q.id = t.quote_id
                        WHERE t.status = 'IN_PROGRESS' AND t.waiting_for IS NULL
                        ORDER BY sent_by
                        LIMIT 1
                        """)
                .query((row, rowNumber) ->
                        row.getObject("sent_by", OffsetDateTime.class).toInstant())
                .optional();
    }

    @Override
    public List<WaitingTransfer> findWaiting(Instant since, String afterId, int size) {
        return jdbc.sql(SELECT + "WHERE t.waiting_for IS NOT NULL AND t.waiting_since < :since AND t.id > :afterId ORDER BY t.id LIMIT :size")
                .param("since", since.atOffset(ZoneOffset.UTC))
                .param("afterId", afterId)
                .param("size", size)
                .query((row, rowNumber) -> (WaitingTransfer) toTransfer(row, rowNumber))
                .list();
    }

    @Override
    public int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore) {
        // The money of a scheduled transfer inside reaches its receiver with DELIVER, so that one is not only a result.
        return jdbc.sql(
                        """
                        SELECT count(*) FROM transfers
                        WHERE waiting_for = :request
                          AND waiting_since < CASE WHEN waiting_for IN ('PAY', 'SEND') OR (waiting_for = 'DELIVER' AND status = 'SCHEDULED')
                                                   THEN :takesMoneyBefore ELSE :recordsResultBefore END
                        """)
                .param("request", request.name())
                .param("takesMoneyBefore", takesMoneyBefore.atOffset(ZoneOffset.UTC))
                .param("recordsResultBefore", recordsResultBefore.atOffset(ZoneOffset.UTC))
                .query(Integer.class)
                .single();
    }

    private Transfer findOne(String sql, String id) {
        return findOptional(sql, id).orElseThrow(() -> new TransferNotFoundException(id));
    }

    private Optional<Transfer> findOptional(String sql, String id) {
        return jdbc.sql(sql)
                .param("id", id)
                .query(TransferRepositoryImpl::toTransfer)
                .optional();
    }

    private static Transfer toTransfer(ResultSet row, int rowNumber) throws SQLException {
        return TRANSFER.mapRow(row, rowNumber).toTransfer(QUOTE.mapRow(row, rowNumber).toQuote());
    }
}
