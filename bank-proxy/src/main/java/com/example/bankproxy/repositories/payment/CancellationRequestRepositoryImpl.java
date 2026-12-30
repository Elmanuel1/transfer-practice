package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.CancellationRow;
import com.example.bankproxy.models.payment.Payment;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.SimplePropertyRowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class CancellationRequestRepositoryImpl implements CancellationRequestRepository {

    private final JdbcClient jdbc;

    @Override
    public Map<String, CancellationRequest> findAll(List<String> paymentIds) {
        return jdbc.sql("SELECT " + CancellationRow.COLUMNS + "FROM cancellation_requests c WHERE c.payment_id = ANY (:ids)")
                .param("ids", paymentIds.toArray(String[]::new))
                .query(new SimplePropertyRowMapper<>(CancellationRow.class))
                .list()
                .stream()
                .collect(Collectors.toMap(CancellationRow::paymentId, row -> Objects.requireNonNull(row.toRequest())));
    }

    @Override
    public void save(DbTransaction tx, Payment before, Payment after) {
        CancellationRequest request = after.cancellation();
        if (Objects.equals(before.cancellation(), request)) {
            return;
        }
        if (request == null) {
            jdbc.sql("DELETE FROM cancellation_requests WHERE payment_id = :id")
                    .param("id", after.order().id().value())
                    .update();
            return;
        }
        jdbc.sql(
                        """
                        INSERT INTO cancellation_requests (payment_id, requested_by, status, reason_code, answer, answer_reason_code,
                                                           messages, message_id, requested_at, sent_at, decided_at)
                        VALUES (:paymentId, :requestedBy, :cancellationStatus, :cancellationReasonCode, :answer, :answerReasonCode,
                                :messages, :messageId, :requestedAt, :sentAt, :decidedAt)
                        ON CONFLICT (payment_id) DO UPDATE
                        SET requested_by = EXCLUDED.requested_by, status = EXCLUDED.status, reason_code = EXCLUDED.reason_code,
                            answer = EXCLUDED.answer, answer_reason_code = EXCLUDED.answer_reason_code, messages = EXCLUDED.messages,
                            message_id = EXCLUDED.message_id, sent_at = EXCLUDED.sent_at, decided_at = EXCLUDED.decided_at
                        """)
                .paramSource(CancellationRow.from(after.order().id(), request))
                .update();
    }
}
