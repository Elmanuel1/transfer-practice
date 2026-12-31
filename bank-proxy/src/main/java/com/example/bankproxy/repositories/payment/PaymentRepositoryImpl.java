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
import java.util.Map;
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
    private final CancellationRequestRepository cancellationRequestRepository;
    private final PaymentChangeRepository paymentChangeRepository;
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

    // MATERIALIZED: the rows are picked once, before the update.
    @Override
    public List<ClaimedPayment<Payment.InProgress>> claimPaymentsToSend(
            DbTransaction tx, int limit, Duration notFoundCountsAfter, Duration claimFor) {
        return jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id
                            FROM payments
                            WHERE next_call = 'SEND' AND next_call_at <= CURRENT_TIMESTAMP
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments
                        SET status = 'IN_PROGRESS', sends = 1, first_sent_at = CURRENT_TIMESTAMP, last_sent_at = CURRENT_TIMESTAMP,
                            next_call = 'FIND_STATUS', next_call_at = CURRENT_TIMESTAMP + CAST(:notFoundCountsAfter AS INTERVAL),
                            claimed_until = CURRENT_TIMESTAMP + CAST(:claimFor AS INTERVAL)
                        FROM next
                        WHERE payments.id = next.id
                        RETURNING payments.*, CURRENT_TIMESTAMP AS now
                        """)
                .param("limit", limit)
                .param("notFoundCountsAfter", notFoundCountsAfter.toString())
                .param("claimFor", claimFor.toString())
                .query(LOCKED)
                .list()
                .stream()
                .map(row -> row.toClaimed(null, Payment.InProgress.class))
                .toList();
    }

    @Override
    public List<ClaimedPayment<Payment.Open>> claimPaymentsToFollowUp(DbTransaction tx, int limit, Duration claimFor) {
        List<LockedRow> rows = jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id
                            FROM payments
                            WHERE next_call <> 'SEND' AND next_call_at <= CURRENT_TIMESTAMP
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments SET claimed_until = CURRENT_TIMESTAMP + CAST(:claimFor AS INTERVAL)
                        FROM next
                        WHERE payments.id = next.id
                        RETURNING payments.*, CURRENT_TIMESTAMP AS now
                        """)
                .param("limit", limit)
                .param("claimFor", claimFor.toString())
                .query(LOCKED)
                .list();
        Map<String, CancellationRequest> requests = findRequests(rows);
        return rows.stream()
                .map(row -> row.toClaimed(requests.get(row.payment().id()), Payment.Open.class))
                .toList();
    }

    // In one order, so two transactions never wait for each other.
    @Override
    public List<LockedPayment<Payment>> findAllForUpdate(DbTransaction tx, List<PaymentId> ids) {
        List<LockedRow> rows = jdbc.sql(
                        "SELECT *, CURRENT_TIMESTAMP AS now FROM payments WHERE id = ANY (:ids) ORDER BY id FOR NO KEY UPDATE")
                .param("ids", ids.stream().map(PaymentId::value).toArray(String[]::new))
                .query(LOCKED)
                .list();
        Map<String, CancellationRequest> requests = findRequests(rows);
        return rows.stream()
                .map(row -> row.with(requests.get(row.payment().id()), Payment.class))
                .toList();
    }

    @Override
    public void updateAll(DbTransaction tx, List<Change> changes) {
        paymentChangeRepository.updateAll(tx, changes);
        changes.forEach(change -> cancellationRequestRepository.save(tx, change.locked().payment(), change.decision().payment()));
    }

    private Map<String, CancellationRequest> findRequests(List<LockedRow> rows) {
        return rows.isEmpty()
                ? Map.of()
                : cancellationRequestRepository.findAll(rows.stream().map(row -> row.payment().id()).toList());
    }

    @Override
    public void insertContradiction(DbTransaction tx, PaymentId id, String code) {
        jdbc.sql("INSERT INTO bank_messages (payment_id, code) VALUES (:id, :code)").param("id", id.value()).param("code", code).update();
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
