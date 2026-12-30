package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.PaymentRow;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class PaymentChangeRepositoryImpl implements PaymentChangeRepository {

    private final JdbcClient jdbc;

    // A result does not say again how often and when the payment was sent.
    @Override
    public void updateAll(DbTransaction tx, List<PaymentRepository.Change> changes) {
        List<PaymentRow> rows = changes.stream()
                .map(change -> PaymentRow.from(change.decision().payment(), change.claimedUntil()))
                .toList();
        jdbc.sql(
                        """
                        UPDATE payments
                        SET status = changed.status, reason_code = changed.reason_code, cancelled_by = changed.cancelled_by,
                            sends = greatest(payments.sends, changed.sends::int),
                            first_sent_at = coalesce(changed.first_sent_at::timestamptz, payments.first_sent_at),
                            last_sent_at = coalesce(changed.last_sent_at::timestamptz, payments.last_sent_at),
                            next_call = changed.next_call, next_call_at = changed.next_call_at::timestamptz,
                            claimed_until = changed.claimed_until::timestamptz
                        FROM unnest(:ids, :statuses, :reasonCodes, :cancelledBy, :sends, :firstSentAt, :lastSentAt, :nextCalls, :nextCallAt, :claimedUntil)
                          AS changed (id, status, reason_code, cancelled_by, sends, first_sent_at, last_sent_at, next_call, next_call_at, claimed_until)
                        WHERE payments.id = changed.id
                        """)
                .param("ids", column(rows, PaymentRow::id))
                .param("statuses", column(rows, PaymentRow::status))
                .param("reasonCodes", column(rows, PaymentRow::reasonCode))
                .param("cancelledBy", column(rows, PaymentRow::cancelledBy))
                .param("sends", column(rows, PaymentRow::sends))
                .param("firstSentAt", column(rows, PaymentRow::firstSentAt))
                .param("lastSentAt", column(rows, PaymentRow::lastSentAt))
                .param("nextCalls", column(rows, PaymentRow::nextCall))
                .param("nextCallAt", column(rows, PaymentRow::nextCallAt))
                .param("claimedUntil", column(rows, PaymentRow::claimedUntil))
                .update();
    }

    private static @Nullable String[] column(List<PaymentRow> rows, Function<PaymentRow, @Nullable Object> value) {
        return rows.stream().map(row -> Objects.toString(value.apply(row), null)).toArray(String[]::new);
    }
}
