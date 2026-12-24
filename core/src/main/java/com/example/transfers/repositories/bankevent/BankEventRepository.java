package com.example.transfers.repositories.bankevent;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.bankevent.BankEvent;
import com.example.transfers.models.bankevent.RecordedBankEvent;
import java.util.Optional;

public interface BankEventRepository {

    /** Throws when the bank already used the id. Waits for a transaction that is inserting the same id. */
    void insert(DbTransaction tx, BankEvent event);

    Optional<RecordedBankEvent> findByBankAndEventId(Bank bank, String eventId);
}
