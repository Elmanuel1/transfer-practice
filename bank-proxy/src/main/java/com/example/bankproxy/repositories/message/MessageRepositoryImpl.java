package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.MessageRow;
import com.example.bankproxy.models.message.MessageType;
import com.example.bankproxy.models.message.UnprocessedMessage;
import com.example.bankproxy.models.payment.PaymentId;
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

    @Override
    public long findNewestUnprocessed() {
        return jdbc.sql("SELECT COALESCE(max(id), 0) AS id FROM bank_messages WHERE type IS NOT NULL AND processed_at IS NULL")
                .query((row, rowNumber) -> row.getLong("id"))
                .single();
    }

    // One that another instance is processing now is here too, so the later ones of its payment wait for it.
    @Override
    public List<UnprocessedMessage> findUnprocessed(long afterId, long newestId, int limit) {
        return jdbc.sql(
                        """
                        SELECT id, payment_id FROM bank_messages
                        WHERE type IS NOT NULL AND processed_at IS NULL AND id > :afterId AND id <= :newestId
                        ORDER BY id
                        LIMIT :limit
                        """)
                .param("afterId", afterId)
                .param("newestId", newestId)
                .param("limit", limit)
                .query((row, rowNumber) -> new UnprocessedMessage(row.getLong("id"), new PaymentId(row.getString("payment_id"))))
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

    @Override
    public Optional<String> findLastFailure(PaymentId paymentId) {
        return jdbc.sql(
                        """
                        SELECT code FROM bank_messages
                        WHERE payment_id = :paymentId AND type = :type AND processed_at IS NOT NULL
                        ORDER BY id DESC
                        LIMIT 1
                        """)
                .param("paymentId", paymentId.value())
                .param("type", MessageType.PAYMENT_FAILED.name())
                .query(String.class)
                .optional();
    }
}
