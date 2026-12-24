package com.example.transfers.repositories.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;

public interface AccountBalanceRepository {

    List<AccountBalance> findByAccountId(String accountId);

    /** Holds the row lock until the transaction ends, so the balance cannot change between the check and the update. */
    AccountBalance findByIdForUpdate(DbTransaction tx, AccountBalanceId id);

    void update(DbTransaction tx, AccountBalance balance);
}
