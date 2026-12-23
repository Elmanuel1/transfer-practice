package com.example.transfers.repositories.bankevent;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.bankevent.BankEvent;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
class BankEventRepositoryImpl implements BankEventRepository {

    private final JdbcClient jdbc;

    @Override
    public boolean insertIfNew(DbTransaction tx, BankEvent event) {
        return jdbc.sql(
                                """
                                INSERT INTO bank_events (bank, event_id, transfer_id, type)
                                VALUES (:bank, :eventId, :transferId, :type)
                                ON CONFLICT DO NOTHING
                                """)
                        .param("bank", event.bank().name())
                        .param("eventId", event.eventId())
                        .param("transferId", event.transferId())
                        .param("type", event.type().name())
                        .update()
                == 1;
    }

    @Override
    public boolean exists(BankEvent event) {
        return jdbc.sql(
                        """
                        SELECT COUNT(*) FROM bank_events
                        WHERE bank = :bank AND event_id = :eventId AND transfer_id = :transferId AND type = :type
                        """)
                        .param("bank", event.bank().name())
                        .param("eventId", event.eventId())
                        .param("transferId", event.transferId())
                        .param("type", event.type().name())
                        .query(Long.class)
                        .single()
                == 1;
    }
}
