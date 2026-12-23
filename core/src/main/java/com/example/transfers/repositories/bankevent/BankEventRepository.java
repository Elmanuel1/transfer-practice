package com.example.transfers.repositories.bankevent;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.bankevent.BankEvent;

public interface BankEventRepository {

    /** Returns false when the bank already used the id. Waits for a transaction that is inserting the same id. */
    boolean insertIfNew(DbTransaction tx, BankEvent event);

    /** The same event: this id, for this transfer and with this type. */
    boolean exists(BankEvent event);
}
