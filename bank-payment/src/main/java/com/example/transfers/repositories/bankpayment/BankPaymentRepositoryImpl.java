package com.example.transfers.repositories.bankpayment;

import com.example.bankclient.models.payment.Sender;
import com.example.transfers.database.TransferMapper;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankpayment.BankPayment;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingForBank;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class BankPaymentRepositoryImpl implements BankPaymentRepository {

    private static final RowMapper<Transfer> TRANSFER = new TransferMapper();
    private static final String FIND_WITH_SENDER = "WITH waiting AS (" + TransferMapper.SELECT
            + """
              WHERE t.id = :id AND t.waiting_for IN ('SEND_TO_BANK', 'RESULT'))
              SELECT waiting.*, u.name AS sender_name, u.street AS sender_street, u.postcode AS sender_postcode,
                     u.town AS sender_town, u.country AS sender_country
              FROM waiting
              JOIN accounts a ON a.id = waiting.account_id
              JOIN users u ON u.id = a.user_id
              """;

    private final JdbcClient jdbc;

    @Override
    public Optional<BankPayment> findWaitingById(String transferId) {
        return jdbc.sql(FIND_WITH_SENDER)
                .param("id", transferId)
                .query((row, rowNumber) -> new BankPayment(
                        (WaitingForBank) TRANSFER.mapRow(row, rowNumber),
                        new Sender(
                                row.getString("account_id"),
                                row.getString("sender_name"),
                                row.getString("sender_street"),
                                row.getString("sender_postcode"),
                                row.getString("sender_town"),
                                row.getString("sender_country"))))
                .optional();
    }

    @Override
    public List<WaitingForBank> findWaiting(Bank bank, Instant since, String afterId, int size) {
        return jdbc.sql(TransferMapper.SELECT + "WHERE t.waiting_for IN ('SEND_TO_BANK', 'RESULT') AND t.waiting_since < :since AND q.bank = :bank AND t.id > :afterId ORDER BY t.id LIMIT :size")
                .param("since", since.atOffset(ZoneOffset.UTC))
                .param("bank", bank.name())
                .param("afterId", afterId)
                .param("size", size)
                .query((row, rowNumber) -> (WaitingForBank) TRANSFER.mapRow(row, rowNumber))
                .list();
    }

    @Override
    public int countWaiting(BankRequest request, Instant since) {
        return jdbc.sql("SELECT count(*) FROM transfers WHERE waiting_for = :request AND waiting_since < :since")
                .param("request", request.name())
                .param("since", since.atOffset(ZoneOffset.UTC))
                .query(Integer.class)
                .single();
    }

    @Override
    public Optional<Instant> findOldestWaitingSince(BankRequest request) {
        return jdbc.sql("SELECT waiting_since FROM transfers WHERE waiting_for = :request ORDER BY waiting_since LIMIT 1")
                .param("request", request.name())
                .query((row, rowNumber) ->
                        row.getObject("waiting_since", OffsetDateTime.class).toInstant())
                .optional();
    }
}
