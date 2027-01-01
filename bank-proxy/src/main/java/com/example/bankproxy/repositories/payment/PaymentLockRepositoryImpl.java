package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRequest;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.ClaimedSend;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentRow;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.bankproxy.repositories.payment.PaymentRepository.LockedPayment;
import com.example.transfers.database.DbTransaction;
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
class PaymentLockRepositoryImpl implements PaymentLockRepository {

    private static final RowMapper<PaymentRow> PAYMENT = new SimplePropertyRowMapper<>(PaymentRow.class);
    private static final RowMapper<LockedRow> LOCKED = (row, rowNumber) -> new LockedRow(
            PAYMENT.mapRow(row, rowNumber),
            row.getObject("now", OffsetDateTime.class).toInstant());

    private final JdbcClient jdbc;
    private final CancellationRequestRepository cancellationRequestRepository;

    @Override
    public Optional<LockedPayment<Payment.Pending>> findNextToSendSkipLocked(DbTransaction tx, Duration dueFor) {
        return jdbc.sql(
                        """
                        SELECT *, CURRENT_TIMESTAMP AS now
                        FROM payments
                        WHERE next_call = 'SEND' AND sends = 0 AND next_call_at <= CURRENT_TIMESTAMP - CAST(:dueFor AS INTERVAL)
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

    // MATERIALIZED: the rows are picked once, before the update. A rejected cancellation request can be there, and a send does not need it.
    @Override
    public List<ClaimedSend> claimPaymentsToSend(DbTransaction tx, int limit, RetryPolicy policy, Duration claimFor) {
        return jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id, next_call_at AS due_since
                            FROM payments
                            WHERE next_call = 'SEND' AND next_call_at <= CURRENT_TIMESTAMP
                              AND (sends = 0 OR next_call_at > CURRENT_TIMESTAMP - CAST(:notFoundValidFor AS INTERVAL))
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments
                        SET status = 'IN_PROGRESS', sends = sends + 1, first_sent_at = coalesce(first_sent_at, CURRENT_TIMESTAMP),
                            last_sent_at = CURRENT_TIMESTAMP,
                            next_call = 'FIND_STATUS', next_call_at = CURRENT_TIMESTAMP + CAST(:notFoundCountsAfter AS INTERVAL),
                            claimed_until = CURRENT_TIMESTAMP + CAST(:claimFor AS INTERVAL)
                        FROM next
                        WHERE payments.id = next.id
                        RETURNING payments.*, CURRENT_TIMESTAMP AS now, due_since
                        """)
                .param("limit", limit)
                .param("notFoundValidFor", policy.statusEvery().toString())
                .param("notFoundCountsAfter", policy.notFoundCountsAfter().toString())
                .param("claimFor", claimFor.toString())
                .query((row, rowNumber) -> new ClaimedSend(
                        LOCKED.mapRow(row, rowNumber).toClaimed(null, Payment.InProgress.class),
                        row.getObject("due_since", OffsetDateTime.class).toInstant()))
                .list();
    }

    // The check is due as long after the "not found" as after any other answer, so a limit that passed since then is told once.
    @Override
    public int updateLateRepeatsToCheck(DbTransaction tx, int limit, RetryPolicy policy) {
        return jdbc.sql(
                        """
                        WITH late AS MATERIALIZED (
                            SELECT id
                            FROM payments
                            WHERE next_call = 'SEND' AND sends > 0
                              AND next_call_at <= CURRENT_TIMESTAMP - CAST(:notFoundValidFor AS INTERVAL)
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments SET next_call = 'FIND_STATUS', next_call_at = next_call_at + CAST(:notFoundValidFor AS INTERVAL)
                        FROM late
                        WHERE payments.id = late.id
                        """)
                .param("limit", limit)
                .param("notFoundValidFor", policy.statusEvery().toString())
                .update();
    }

    // The first condition is the one of the index.
    @Override
    public List<ClaimedPayment<Payment.Open>> claimPaymentsToAskAbout(DbTransaction tx, NextCall.Kind kind, int limit, Duration claimFor) {
        List<LockedRow> rows = jdbc.sql(
                        """
                        WITH next AS MATERIALIZED (
                            SELECT id
                            FROM payments
                            WHERE next_call <> 'SEND' AND next_call = :kind AND next_call_at <= CURRENT_TIMESTAMP
                              AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                            ORDER BY next_call_at
                            LIMIT :limit
                            FOR NO KEY UPDATE SKIP LOCKED)
                        UPDATE payments SET claimed_until = CURRENT_TIMESTAMP + CAST(:claimFor AS INTERVAL)
                        FROM next
                        WHERE payments.id = next.id
                        RETURNING payments.*, CURRENT_TIMESTAMP AS now
                        """)
                .param("kind", kind.name())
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

    private Map<String, CancellationRequest> findRequests(List<LockedRow> rows) {
        return rows.isEmpty()
                ? Map.of()
                : cancellationRequestRepository.findAll(rows.stream().map(row -> row.payment().id()).toList());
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
