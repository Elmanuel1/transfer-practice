package com.example.bankproxy.repositories.returnedpayment;

import com.example.bankproxy.exception.ReturnNotFoundException;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.returnedpayment.ReturnedPayment;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.currency.Currency;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class ReturnedPaymentRepositoryImpl implements ReturnedPaymentRepository {

    private final JdbcClient jdbc;

    @Override
    public List<ReturnedPayment> findUnconfirmed(int limit) {
        return jdbc.sql(
                        """
                        SELECT r.payment_id, r.amount, p.currency, r.reason_code, r.received_at
                        FROM returns r JOIN payments p ON p.id = r.payment_id
                        WHERE r.confirmed_at IS NULL
                        ORDER BY r.received_at
                        LIMIT :limit
                        """)
                .param("limit", limit)
                .query((row, rowNumber) -> new ReturnedPayment(
                        new PaymentId(row.getString("payment_id")),
                        row.getBigDecimal("amount"),
                        Currency.valueOf(row.getString("currency")),
                        row.getString("reason_code"),
                        row.getObject("received_at", OffsetDateTime.class).toInstant()))
                .list();
    }

    @Override
    public void updateConfirmed(DbTransaction tx, PaymentId id) {
        int found = jdbc.sql(
                        "UPDATE returns SET confirmed_at = COALESCE(confirmed_at, CURRENT_TIMESTAMP) WHERE payment_id = :id")
                .param("id", id.value())
                .update();
        if (found == 0) {
            throw new ReturnNotFoundException(id.value());
        }
    }

    @Override
    public void insertMark(DbTransaction tx) {
        jdbc.sql("SELECT pg_logical_emit_message(true, 'bank-proxy', '')").query(row -> {});
    }
}
