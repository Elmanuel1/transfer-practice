package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.MessageRow;
import com.example.bankproxy.models.message.MessageType;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyWait;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.DataClassRowMapper;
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
    public Optional<Instant> findOldestUnprocessed() {
        return jdbc.sql("SELECT received_at FROM bank_messages WHERE type IS NOT NULL AND processed_at IS NULL ORDER BY id LIMIT 1")
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    // In the order in which findAllForUpdate locks the payments, so two transactions never wait for each other. The index needs
    // the check for NULL. A type that only a newer version knows waits until that version runs again.
    @Override
    public List<BankMessage> claimNextMessages(DbTransaction tx, int limit) {
        return jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id FROM bank_messages
                            WHERE type IS NOT NULL AND processed_at IS NULL AND type = ANY (:types)
                              AND (try_again_at IS NULL OR try_again_at <= CURRENT_TIMESTAMP)
                            ORDER BY id
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED),
                        processed AS (
                            UPDATE bank_messages SET processed_at = CURRENT_TIMESTAMP FROM next WHERE bank_messages.id = next.id
                            RETURNING bank_messages.*)
                        SELECT message_id, payment_id, type, code, reason_code, amount, currency, cancellation_request_id
                        FROM processed
                        ORDER BY payment_id, id
                        """)
                .param("types", Arrays.stream(MessageType.values()).map(Enum::name).toArray(String[]::new))
                .param("limit", limit)
                .query(DataClassRowMapper.newInstance(MessageRow.class))
                .stream()
                .map(MessageRow::toMessage)
                .toList();
    }

    @Override
    public void saveNextTry(DbTransaction tx, String messageId, Duration after) {
        jdbc.sql(
                        """
                        UPDATE bank_messages SET try_again_at = CURRENT_TIMESTAMP + CAST(:after AS INTERVAL)
                        WHERE message_id = :messageId AND processed_at IS NULL
                        """)
                .param("after", after.toString())
                .param("messageId", messageId)
                .update();
    }

    @Override
    public Optional<String> findLastFailure(PaymentId paymentId) {
        return jdbc.sql(
                        """
                        SELECT code FROM bank_messages
                        WHERE payment_id = :paymentId AND type = :type
                        ORDER BY id DESC
                        LIMIT 1
                        """)
                .param("paymentId", paymentId.value())
                .param("type", MessageType.PAYMENT_FAILED.name())
                .query(String.class)
                .optional();
    }
}
