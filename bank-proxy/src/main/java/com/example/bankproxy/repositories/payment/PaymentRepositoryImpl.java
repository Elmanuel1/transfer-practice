package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.CancellationRow;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentRow;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.SimplePropertyRowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class PaymentRepositoryImpl implements PaymentRepository {

    private static final RowMapper<PaymentRow> PAYMENT = new SimplePropertyRowMapper<>(PaymentRow.class);
    private static final RowMapper<CancellationRow> CANCELLATION = new SimplePropertyRowMapper<>(CancellationRow.class);
    private static final RowMapper<LockedRow> LOCKED = (row, rowNumber) -> new LockedRow(
            PAYMENT.mapRow(row, rowNumber),
            row.getObject("now", OffsetDateTime.class).toInstant());
    /** Both tables have a status and a reason. */
    private static final String CANCELLATION_COLUMNS =
            """
            c.payment_id, c.requested_by, c.status AS cancellation_status, c.reason_code AS cancellation_reason_code, c.answer,
            c.answer_reason_code, COALESCE(c.messages, 0) AS messages, c.message_id, c.requested_at, c.sent_at, c.decided_at
            """;

    private final JdbcClient jdbc;

    @Override
    public boolean insert(DbTransaction tx, Payment.Pending payment) {
        return jdbc.sql(
                                """
                                INSERT INTO payments (id, amount, currency, sender_account_id, sender_name, sender_street, sender_postcode,
                                                      sender_town, sender_country, receiver_name, receiver_bank, receiver_account_number,
                                                      message, status, next_call, next_call_at)
                                VALUES (:id, :amount, :currency, :senderAccountId, :senderName, :senderStreet, :senderPostcode,
                                        :senderTown, :senderCountry, :receiverName, :receiverBank, :receiverAccountNumber,
                                        :message, :status, CASE WHEN :receiverName::VARCHAR IS NULL THEN 'FIND_STATUS' ELSE 'SEND' END,
                                        CURRENT_TIMESTAMP)
                                ON CONFLICT (id) DO NOTHING
                                """)
                        .paramSource(PaymentRow.from(payment, null))
                        .update()
                == 1;
    }

    @Override
    public List<Payment> findAll(List<PaymentId> ids) {
        return jdbc.sql("SELECT p.*, " + CANCELLATION_COLUMNS
                        + "FROM payments p LEFT JOIN cancellation_requests c ON c.payment_id = p.id WHERE p.id = ANY (:ids)")
                .param("ids", ids.stream().map(PaymentId::value).toArray(String[]::new))
                .query((row, rowNumber) -> PAYMENT
                        .mapRow(row, rowNumber)
                        .toPayment(CANCELLATION.mapRow(row, rowNumber).toRequest()))
                .list();
    }

    @Override
    public Optional<LockedPayment<Payment.Pending>> findNextToSendForUpdate(DbTransaction tx) {
        // One with a cancellation request is never due to be sent.
        return findNext(true).map(row -> row.with(null, Payment.Pending.class));
    }

    @Override
    public Optional<LockedPayment<Payment.Open>> findNextToAskForUpdate(DbTransaction tx) {
        return findNext(false).map(row -> row.with(findCancellation(row.payment().id()), Payment.Open.class));
    }

    @Override
    public LockedPayment<Payment> findByIdForUpdate(DbTransaction tx, PaymentId id) {
        return findReportedForUpdate(tx, id).orElseThrow();
    }

    @Override
    public Optional<LockedPayment<Payment>> findReportedForUpdate(DbTransaction tx, PaymentId id) {
        return jdbc.sql("SELECT *, CURRENT_TIMESTAMP AS now FROM payments WHERE id = :id FOR UPDATE")
                .param("id", id.value())
                .query(LOCKED)
                .optional()
                .map(row -> row.with(findCancellation(id.value()), Payment.class));
    }

    @Override
    public void updateOpen(DbTransaction tx, LockedPayment<?> locked, Payment.Open payment, @Nullable Instant claimedUntil) {
        jdbc.sql(
                        """
                        UPDATE payments
                        SET status = :status, sends = :sends, first_sent_at = :firstSentAt, last_sent_at = :lastSentAt,
                            next_call = :nextCall, next_call_at = :nextCallAt, claimed_until = :claimedUntil
                        WHERE id = :id
                        """)
                .paramSource(PaymentRow.from(payment, claimedUntil))
                .update();
        saveCancellation(locked.payment(), payment);
    }

    @Override
    public void updateResult(DbTransaction tx, LockedPayment<?> locked, Payment.Final result) {
        jdbc.sql(
                        """
                        UPDATE payments
                        SET status = :status, reason_code = :reasonCode, cancelled_by = :cancelledBy, next_call = NULL,
                            next_call_at = NULL, claimed_until = NULL
                        WHERE id = :id
                        """)
                .paramSource(PaymentRow.from(result, null))
                .update();
        saveCancellation(locked.payment(), result);
    }

    @Override
    public boolean insertMessage(DbTransaction tx, @Nullable String messageId, PaymentId id, String code) {
        return jdbc.sql(
                                """
                                INSERT INTO bank_messages (message_id, payment_id, code) VALUES (:messageId, :id, :code)
                                ON CONFLICT DO NOTHING
                                """)
                        .param("messageId", messageId)
                        .param("id", id.value())
                        .param("code", code)
                        .update()
                == 1;
    }

    @Override
    public boolean insertReturn(DbTransaction tx, LockedPayment<?> locked, @Nullable String reasonCode) {
        // The change of the payment is what tells the transfer side.
        return jdbc.sql(
                                """
                                WITH returned AS (
                                    INSERT INTO returns (payment_id, amount, reason_code) VALUES (:id, :amount, :reasonCode)
                                    ON CONFLICT DO NOTHING
                                    RETURNING payment_id)
                                UPDATE payments SET returned_at = CURRENT_TIMESTAMP FROM returned WHERE id = returned.payment_id
                                """)
                        .param("id", locked.payment().order().id().value())
                        .param("amount", locked.payment().order().amount())
                        .param("reasonCode", reasonCode)
                        .update()
                == 1;
    }

    @Override
    public void insertMark(DbTransaction tx) {
        jdbc.sql("SELECT pg_logical_emit_message(true, 'bank-proxy', '')").query(row -> {});
    }

    private Optional<LockedRow> findNext(boolean toSend) {
        return jdbc.sql(
                        """
                        SELECT *, CURRENT_TIMESTAMP AS now
                        FROM payments
                        WHERE (next_call = 'SEND') = :toSend AND next_call_at <= CURRENT_TIMESTAMP
                          AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                        ORDER BY next_call_at
                        LIMIT 1
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("toSend", toSend)
                .query(LOCKED)
                .optional();
    }

    // On its own, after the lock: a join would show the request as it was before the wait for the lock.
    private @Nullable CancellationRequest findCancellation(String paymentId) {
        return jdbc.sql("SELECT " + CANCELLATION_COLUMNS + "FROM cancellation_requests c WHERE c.payment_id = :id")
                .param("id", paymentId)
                .query(CANCELLATION)
                .optional()
                .map(CancellationRow::toRequest)
                .orElse(null);
    }

    private void saveCancellation(Payment before, Payment after) {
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

    private record LockedRow(PaymentRow payment, Instant now) {

        <P extends Payment> LockedPayment<P> with(@Nullable CancellationRequest cancellation, Class<P> state) {
            OffsetDateTime claimedUntil = payment.claimedUntil();
            return new LockedPayment<>(
                    state.cast(payment.toPayment(cancellation)), now, claimedUntil == null ? null : claimedUntil.toInstant());
        }
    }
}
