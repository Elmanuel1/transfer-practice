package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentRow;
import com.example.bankproxy.models.payment.ResultCode;
import com.example.transfers.database.DbTransaction;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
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
                                        :message, :status, 'SEND', CURRENT_TIMESTAMP)
                                ON CONFLICT (id) DO NOTHING
                                """)
                        .paramSource(PaymentRow.from(payment))
                        .update()
                == 1;
    }

    @Override
    public List<Payment> findAll(List<PaymentId> ids) {
        return jdbc.sql("SELECT * FROM payments WHERE id = ANY (:ids)")
                .param("ids", ids.stream().map(PaymentId::value).toArray(String[]::new))
                .query((row, rowNumber) -> toPayment(row))
                .list();
    }

    @Override
    public Optional<LockedPayment<Payment.Pending>> findNextToSendForUpdate(DbTransaction tx) {
        return findNext("SEND", Payment.Pending.class);
    }

    @Override
    public Optional<LockedPayment<Payment.InProgress>> findNextToCheckForUpdate(DbTransaction tx) {
        return findNext("FIND_STATUS", Payment.InProgress.class);
    }

    @Override
    public LockedPayment<Payment> findByIdForUpdate(DbTransaction tx, PaymentId id) {
        return jdbc.sql("SELECT *, CURRENT_TIMESTAMP AS now FROM payments WHERE id = :id FOR UPDATE")
                .param("id", id.value())
                .query((row, rowNumber) -> toLocked(row, Payment.class))
                .single();
    }

    @Override
    public void updateClaim(DbTransaction tx, LockedPayment<?> locked, ClaimedPayment claimed) {
        updateInProgress(claimed.payment(), claimed.claimedUntil().atOffset(ZoneOffset.UTC));
    }

    @Override
    public void updateNextCheck(DbTransaction tx, LockedPayment<?> locked, Payment.InProgress payment) {
        updateInProgress(payment, null);
    }

    @Override
    public void updateResult(DbTransaction tx, LockedPayment<?> locked, Payment.Final result) {
        jdbc.sql(
                        """
                        UPDATE payments
                        SET status = :status, reason_code = :reasonCode, next_call = NULL, next_call_at = NULL, claimed_until = NULL
                        WHERE id = :id
                        """)
                .param("id", result.order().id().value())
                .param("status", result.status().name())
                .param("reasonCode", result instanceof Payment.NotPaid notPaid ? notPaid.reasonCode() : null)
                .update();
    }

    @Override
    public void insertMessage(DbTransaction tx, LockedPayment<?> locked, ResultCode code) {
        jdbc.sql("INSERT INTO bank_messages (payment_id, code) VALUES (:id, :code)")
                .param("id", locked.payment().order().id().value())
                .param("code", code.name())
                .update();
    }

    @Override
    public void insertMark(DbTransaction tx) {
        jdbc.sql("SELECT pg_logical_emit_message(true, 'bank-proxy', '')").query(row -> {});
    }

    private <P extends Payment> Optional<LockedPayment<P>> findNext(String call, Class<P> state) {
        return jdbc.sql(
                        """
                        SELECT *, CURRENT_TIMESTAMP AS now
                        FROM payments
                        WHERE next_call = :call AND next_call_at <= CURRENT_TIMESTAMP
                          AND (claimed_until IS NULL OR claimed_until <= CURRENT_TIMESTAMP)
                        ORDER BY next_call_at
                        LIMIT 1
                        FOR UPDATE SKIP LOCKED
                        """)
                .param("call", call)
                .query((row, rowNumber) -> toLocked(row, state))
                .optional();
    }

    private void updateInProgress(Payment.InProgress payment, @Nullable OffsetDateTime claimedUntil) {
        jdbc.sql(
                        """
                        UPDATE payments
                        SET status = 'IN_PROGRESS', sends = :sends, first_sent_at = :firstSentAt, last_sent_at = :lastSentAt,
                            next_call = 'FIND_STATUS', next_call_at = :nextCallAt, claimed_until = :claimedUntil
                        WHERE id = :id
                        """)
                .param("id", payment.order().id().value())
                .param("sends", payment.count().sends())
                .param("firstSentAt", payment.count().firstAt().atOffset(ZoneOffset.UTC))
                .param("lastSentAt", payment.count().lastAt().atOffset(ZoneOffset.UTC))
                .param("nextCallAt", payment.nextCheckAt().atOffset(ZoneOffset.UTC))
                .param("claimedUntil", claimedUntil, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private static Payment toPayment(ResultSet row) throws SQLException {
        return PAYMENT.mapRow(row, 0).toPayment();
    }

    private static <P extends Payment> LockedPayment<P> toLocked(ResultSet row, Class<P> state) throws SQLException {
        OffsetDateTime claimedUntil = row.getObject("claimed_until", OffsetDateTime.class);
        Instant now = row.getObject("now", OffsetDateTime.class).toInstant();
        return new LockedPayment<>(
                state.cast(toPayment(row)), now, claimedUntil == null ? null : claimedUntil.toInstant());
    }
}
