package com.example.transfers.repositories.bankevent;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.BankEventIdReusedException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankevent.BankEvent;
import com.example.transfers.models.bankevent.BankEventType;
import com.example.transfers.models.bankevent.RecordedBankEvent;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class BankEventRepositoryImpl implements BankEventRepository {

    private final JdbcClient jdbc;

    @Override
    public void insert(DbTransaction tx, BankEvent event) {
        try {
            jdbc.sql(
                            """
                            INSERT INTO bank_events (bank, event_id, transfer_id, type)
                            VALUES (:bank, :eventId, :transferId, :type)
                            """)
                    .param("bank", event.bank().name())
                    .param("eventId", event.eventId())
                    .param("transferId", event.transferId())
                    .param("type", event.type().name())
                    .update();
        } catch (DuplicateKeyException exception) {
            // The caller locked the transfer and did not find the id, so it was just used for another transfer.
            throw new BankEventIdReusedException(event.transferId(), event.bank().name(), event.eventId(), exception);
        }
    }

    @Override
    public Optional<RecordedBankEvent> findByBankAndEventId(Bank bank, String eventId) {
        return jdbc.sql("SELECT transfer_id, type FROM bank_events WHERE bank = :bank AND event_id = :eventId")
                .param("bank", bank.name())
                .param("eventId", eventId)
                .query((row, rowNumber) -> new RecordedBankEvent(
                        row.getString("transfer_id"), BankEventType.valueOf(row.getString("type"))))
                .optional();
    }
}
