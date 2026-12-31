package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.MessageRow;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyWait;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class MessageRepositoryImpl implements MessageRepository {

    private final JdbcClient jdbc;
    private final StandbyWait standby;

    @Override
    public boolean insert(DbTransaction tx, BankMessage message) {
        int saved = jdbc.sql(
                        """
                        INSERT INTO bank_messages (message_id, payment_id, type, code, reason_code, amount, currency, cancellation_request_id)
                        VALUES (:messageId, :paymentId, :type, :code, :reasonCode, :amount, :currency, :cancellationRequestId)
                        ON CONFLICT DO NOTHING
                        """)
                .paramSource(MessageRow.from(message))
                .update();
        if (saved == 0) {
            standby.waitAtCommit(tx);
        }
        return saved == 1;
    }

    // One that another instance is processing now still counts as earlier, because its change is not committed.
    @Override
    public List<Long> findUnprocessed(int limit) {
        return jdbc.sql(
                        """
                        SELECT next.id
                        FROM bank_messages next
                        LEFT JOIN bank_messages earlier
                          ON earlier.payment_id = next.payment_id AND earlier.id < next.id
                          AND earlier.type IS NOT NULL AND earlier.processed_at IS NULL
                        WHERE next.type IS NOT NULL AND next.processed_at IS NULL AND earlier.id IS NULL
                        ORDER BY next.id
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .query((row, rowNumber) -> row.getLong("id"))
                .list();
    }

    @Override
    public Optional<Instant> findOldestUnprocessed() {
        return jdbc.sql("SELECT received_at FROM bank_messages WHERE type IS NOT NULL AND processed_at IS NULL ORDER BY id LIMIT 1")
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    @Override
    public Optional<BankMessage> updateProcessedSkipLocked(DbTransaction tx, long id) {
        return jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id FROM bank_messages WHERE id = :id AND processed_at IS NULL FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE bank_messages SET processed_at = CURRENT_TIMESTAMP FROM next WHERE bank_messages.id = next.id
                        RETURNING message_id, payment_id, type, code, reason_code, amount, currency, cancellation_request_id
                        """)
                .param("id", id)
                .query(MessageRow.class)
                .optional()
                .map(MessageRow::toMessage);
    }
}
