package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.Payment;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.bankproxy.models.payment.PaymentRow;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import lombok.RequiredArgsConstructor;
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
        return jdbc.sql(
                        """
                        SELECT id, amount, currency, sender_account_id, sender_name, sender_street, sender_postcode, sender_town,
                               sender_country, receiver_name, receiver_bank, receiver_account_number, message, status,
                               reason_code, cancelled_by
                        FROM payments
                        WHERE id = ANY (:ids)
                        """)
                .param("ids", ids.stream().map(PaymentId::value).toArray(String[]::new))
                .query((row, rowNumber) -> PAYMENT.mapRow(row, rowNumber).toPayment())
                .list();
    }

    @Override
    public void insertMark(DbTransaction tx) {
        jdbc.sql("SELECT pg_logical_emit_message(true, 'bank-proxy', '')").query(row -> {});
    }
}
