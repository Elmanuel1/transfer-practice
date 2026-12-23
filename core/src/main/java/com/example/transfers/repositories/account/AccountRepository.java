package com.example.transfers.repositories.account;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.account.BalanceId;

public interface AccountRepository {

    Account findById(String id);

    /** Holds the row lock until the transaction ends, so the balance cannot change between the check and the update. */
    Balance findBalanceForUpdate(DbTransaction tx, BalanceId id);

    void updateBalance(DbTransaction tx, Balance balance);
}
