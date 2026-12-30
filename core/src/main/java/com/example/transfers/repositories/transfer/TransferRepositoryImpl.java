package com.example.transfers.repositories.transfer;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.TransferMapper;
import com.example.transfers.exception.TransferNotFoundException;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferRow;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class TransferRepositoryImpl implements TransferRepository {

    private static final String SELECT_BY_ID = TransferMapper.SELECT + "WHERE t.id = :id";

    /** Scheduled, not sent, and its payment date has come. */
    private static final String DUE = TransferMapper.TABLES + "WHERE t.status = 'SCHEDULED' AND t.waiting_for IS NULL AND q.payment_date <= :day ";

    private final JdbcClient jdbc;

    @Override
    public Transfer findById(String id) {
        return findOne(SELECT_BY_ID, id);
    }

    @Override
    public Transfer findByIdForUpdate(DbTransaction tx, String id) {
        return findOne(SELECT_BY_ID + " FOR NO KEY UPDATE OF t", id);
    }

    @Override
    public Optional<Transfer> findByQuoteId(DbTransaction tx, String quoteId) {
        return findOptional(TransferMapper.SELECT + "WHERE t.quote_id = :id", quoteId);
    }

    @Override
    public boolean insert(DbTransaction tx, Transfer transfer) {
        return jdbc.sql(
                        """
                        INSERT INTO transfers (id, quote_id, status, return_received, reason_code, exchange_rate,
                                               received_amount, waiting_for, waiting_since, cancellation)
                        VALUES (:transferId, :quoteId, :status, :returnReceived, :reasonCode, :usedExchangeRate,
                                :paidAmount, :waitingFor, :waitingSince, :cancellation)
                        ON CONFLICT (quote_id) DO NOTHING
                        """)
                .paramSource(TransferRow.from(transfer))
                .update() == 1;
    }

    @Override
    public void update(DbTransaction tx, Transfer transfer) {
        jdbc.sql(
                        """
                        UPDATE transfers
                        SET status = :status, return_received = :returnReceived, reason_code = :reasonCode,
                            exchange_rate = :usedExchangeRate, received_amount = :paidAmount,
                            waiting_for = :waitingFor, waiting_since = :waitingSince, cancellation = :cancellation
                        WHERE id = :transferId
                        """)
                .paramSource(TransferRow.from(transfer))
                .update();
    }

    @Override
    public List<String> findDueIds(LocalDate day) {
        return jdbc.sql("SELECT t.id " + DUE + "ORDER BY q.payment_date, t.id")
                .param("day", day)
                .query((row, rowNumber) -> row.getString("id"))
                .list();
    }

    @Override
    public Optional<LocalDate> findOldestDueDate(LocalDate day) {
        return jdbc.sql("SELECT q.payment_date " + DUE + "ORDER BY q.payment_date LIMIT 1")
                .param("day", day)
                .query((row, rowNumber) -> row.getObject("payment_date", LocalDate.class))
                .optional();
    }

    private Transfer findOne(String sql, String id) {
        return findOptional(sql, id).orElseThrow(() -> new TransferNotFoundException(id));
    }

    private Optional<Transfer> findOptional(String sql, String id) {
        return jdbc.sql(sql)
                .param("id", id)
                .query(new TransferMapper())
                .optional();
    }
}
