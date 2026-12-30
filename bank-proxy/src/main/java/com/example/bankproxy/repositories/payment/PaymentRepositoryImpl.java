package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.CancellationRow;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentRow;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyWait;
import java.time.Duration;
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

    private final JdbcClient jdbc;
    private final CancellationRequestRepository cancellations;
    private final BankMessageRepository messages;
    private final StandbyWait standby;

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
    public List<Payment> findAll(DbTransaction tx, List<PaymentId> ids) {
        List<Payment> found = jdbc.sql("SELECT p.*, " + CancellationRow.COLUMNS
                        + "FROM payments p LEFT JOIN cancellation_requests c ON c.payment_id = p.id WHERE p.id = ANY (:ids)")
                .param("ids", ids.stream().map(PaymentId::value).toArray(String[]::new))
                .query((row, rowNumber) -> PAYMENT
                        .mapRow(row, rowNumber)
                        .toPayment(CANCELLATION.mapRow(row, rowNumber).toRequest()))
                .list();
        standby.waitAtCommit(tx);
        return found;
    }

    @Override
    public Optional<Instant> findOldestOpen() {
        return jdbc.sql("SELECT created_at FROM payments WHERE next_call_at IS NOT NULL ORDER BY created_at LIMIT 1")
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    @Override
    public Optional<LockedPayment<Payment.Pending>> findNextToSendSkipLocked(DbTransaction tx, Duration dueFor) {
        return jdbc.sql(
                        """
                        SELECT *, CURRENT_TIMESTAMP AS now
                        FROM payments
                        WHERE next_call = 'SEND' AND next_call_at <= CURRENT_TIMESTAMP - CAST(:dueFor AS INTERVAL)
                          AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                        ORDER BY next_call_at
                        LIMIT 1
                        FOR NO KEY UPDATE SKIP LOCKED
                        """)
                .param("dueFor", dueFor.toString())
                .query(LOCKED)
                .optional()
                .map(row -> row.with(null, Payment.Pending.class));
    }

    // MATERIALIZED: the row is picked once, before the update.
    @Override
    public Optional<ClaimedPayment<Payment.InProgress>> updateNextToSendSkipLocked(
            DbTransaction tx, Duration notFoundCountsAfter, Duration claimFor) {
        return jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id
                            FROM payments
                            WHERE next_call = 'SEND' AND next_call_at <= CURRENT_TIMESTAMP
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT 1
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments
                        SET status = 'IN_PROGRESS', sends = 1, first_sent_at = CURRENT_TIMESTAMP, last_sent_at = CURRENT_TIMESTAMP,
                            next_call = 'FIND_STATUS', next_call_at = CURRENT_TIMESTAMP + CAST(:notFoundCountsAfter AS INTERVAL),
                            claimed_until = CURRENT_TIMESTAMP + CAST(:claimFor AS INTERVAL)
                        FROM next
                        WHERE payments.id = next.id
                        RETURNING payments.*, CURRENT_TIMESTAMP AS now
                        """)
                .param("notFoundCountsAfter", notFoundCountsAfter.toString())
                .param("claimFor", claimFor.toString())
                .query(LOCKED)
                .optional()
                .map(row -> row.toClaimed(null, Payment.InProgress.class));
    }

    @Override
    public Optional<ClaimedPayment<Payment.Open>> updateNextToAskSkipLocked(DbTransaction tx, Duration claimFor) {
        return jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id
                            FROM payments
                            WHERE next_call <> 'SEND' AND next_call_at <= CURRENT_TIMESTAMP
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT 1
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments SET claimed_until = CURRENT_TIMESTAMP + CAST(:claimFor AS INTERVAL)
                        FROM next
                        WHERE payments.id = next.id
                        RETURNING payments.*, CURRENT_TIMESTAMP AS now
                        """)
                .param("claimFor", claimFor.toString())
                .query(LOCKED)
                .optional()
                .map(row -> row.toClaimed(cancellations.findByPaymentId(row.payment().id()).orElse(null), Payment.Open.class));
    }

    @Override
    public Optional<LockedPayment<Payment>> findByIdForUpdate(DbTransaction tx, PaymentId id) {
        return jdbc.sql("SELECT *, CURRENT_TIMESTAMP AS now FROM payments WHERE id = :id FOR NO KEY UPDATE")
                .param("id", id.value())
                .query(LOCKED)
                .optional()
                .map(row -> row.with(cancellations.findByPaymentId(id.value()).orElse(null), Payment.class));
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
        cancellations.save(tx, locked.payment(), payment);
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
        cancellations.save(tx, locked.payment(), result);
    }

    @Override
    public boolean insertMessage(DbTransaction tx, @Nullable String messageId, PaymentId id, String code) {
        return messages.insert(tx, messageId, id, code);
    }

    @Override
    public boolean insertReturn(DbTransaction tx, LockedPayment<?> locked, @Nullable String reasonCode) {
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

    private record LockedRow(PaymentRow payment, Instant now) {

        <P extends Payment> LockedPayment<P> with(@Nullable CancellationRequest cancellation, Class<P> state) {
            return new LockedPayment<>(state.cast(payment.toPayment(cancellation)), now, payment.toClaimedUntil());
        }

        <P extends Payment.Open> ClaimedPayment<P> toClaimed(@Nullable CancellationRequest cancellation, Class<P> state) {
            return new ClaimedPayment<>(
                    state.cast(payment.toPayment(cancellation)), now, Objects.requireNonNull(payment.toClaimedUntil()));
        }
    }
}
