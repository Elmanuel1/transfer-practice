package com.example.bankproxy.repositories.payment;

import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.database.StandbyWait;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class BankMessageRepositoryImpl implements BankMessageRepository {

    private final JdbcClient jdbc;
    private final StandbyWait standby;

    @Override
    public boolean insert(DbTransaction tx, @Nullable String messageId, PaymentId paymentId, String code) {
        int saved = jdbc.sql(
                        """
                        INSERT INTO bank_messages (message_id, payment_id, code) VALUES (:messageId, :paymentId, :code)
                        ON CONFLICT DO NOTHING
                        """)
                .param("messageId", messageId)
                .param("paymentId", paymentId.value())
                .param("code", code)
                .update();
        if (saved == 0) {
            standby.waitAtCommit(tx);
        }
        return saved == 1;
    }
}
