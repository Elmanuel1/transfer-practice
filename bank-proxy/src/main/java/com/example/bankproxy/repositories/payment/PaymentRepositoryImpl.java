package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.CancellationRow;
import com.example.bankproxy.models.payment.ClaimedPayment;
import com.example.bankproxy.models.payment.ClaimedSend;
import com.example.bankproxy.models.payment.NextCall;
import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentRow;
import com.example.bankproxy.models.payment.RetryPolicy;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyWait;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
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
    private static final RowMapper<CancellationRow> CANCELLATION = new SimplePropertyRowMapper<>(CancellationRow.class);

    private final JdbcClient jdbc;
    private final CancellationRequestRepository cancellationRequestRepository;
    private final PaymentChangeRepository paymentChangeRepository;
    private final PaymentLockRepository paymentLockRepository;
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
        return paymentLockRepository.findNextToSendSkipLocked(tx, dueFor);
    }

    @Override
    public List<ClaimedSend> claimPaymentsToSend(DbTransaction tx, int limit, RetryPolicy policy, Duration claimFor) {
        return paymentLockRepository.claimPaymentsToSend(tx, limit, policy, claimFor);
    }

    @Override
    public int updateLateRepeatsToCheck(DbTransaction tx, int limit, RetryPolicy policy) {
        return paymentLockRepository.updateLateRepeatsToCheck(tx, limit, policy);
    }

    @Override
    public List<ClaimedPayment<Payment.Open>> claimPaymentsToAskAbout(DbTransaction tx, NextCall.Kind kind, int limit, Duration claimFor) {
        return paymentLockRepository.claimPaymentsToAskAbout(tx, kind, limit, claimFor);
    }

    @Override
    public List<LockedPayment<Payment>> findAllForUpdate(DbTransaction tx, List<PaymentId> ids) {
        return paymentLockRepository.findAllForUpdate(tx, ids);
    }

    @Override
    public void updateAll(DbTransaction tx, List<Change> changes) {
        paymentChangeRepository.updateAll(tx, changes);
        changes.forEach(change -> cancellationRequestRepository.save(tx, change.locked().payment(), change.decision().payment()));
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
}
