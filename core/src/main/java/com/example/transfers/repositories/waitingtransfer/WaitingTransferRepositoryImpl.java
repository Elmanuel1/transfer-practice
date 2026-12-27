package com.example.transfers.repositories.waitingtransfer;

import com.example.transfers.database.TransferMapper;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingTransfer;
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
class WaitingTransferRepositoryImpl implements WaitingTransferRepository {

    private static final RowMapper<Transfer> TRANSFER = new TransferMapper();

    private final JdbcClient jdbc;

    @Override
    public Optional<Instant> findOldestWaitingSince(LedgerRequest request) {
        return jdbc.sql(
                        """
                        SELECT waiting_since FROM transfers
                        WHERE waiting_for = :request
                        ORDER BY waiting_since
                        LIMIT 1
                        """)
                .param("request", request.name())
                .query((row, rowNumber) ->
                        row.getObject("waiting_since", OffsetDateTime.class).toInstant())
                .optional();
    }

    @Override
    public List<WaitingTransfer> findWaiting(Instant since, String afterId, int size) {
        return jdbc.sql(TransferMapper.SELECT + "WHERE t.waiting_for IN ('PAY', 'SEND', 'DELIVER', 'RETURN') AND t.waiting_since < :since AND t.id > :afterId ORDER BY t.id LIMIT :size")
                .param("since", since.atOffset(ZoneOffset.UTC))
                .param("afterId", afterId)
                .param("size", size)
                .query((row, rowNumber) -> (WaitingTransfer) TRANSFER.mapRow(row, rowNumber))
                .list();
    }

    @Override
    public int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore) {
        // The money of a scheduled transfer inside reaches its receiver with DELIVER, so that one is not only a result.
        return jdbc.sql(
                        """
                        SELECT count(*) FROM transfers
                        WHERE waiting_for = :request
                          AND waiting_since < CASE WHEN waiting_for IN ('PAY', 'SEND') OR (waiting_for = 'DELIVER' AND status = 'SCHEDULED')
                                                   THEN :takesMoneyBefore ELSE :recordsResultBefore END
                        """)
                .param("request", request.name())
                .param("takesMoneyBefore", takesMoneyBefore.atOffset(ZoneOffset.UTC))
                .param("recordsResultBefore", recordsResultBefore.atOffset(ZoneOffset.UTC))
                .query(Integer.class)
                .single();
    }
}
