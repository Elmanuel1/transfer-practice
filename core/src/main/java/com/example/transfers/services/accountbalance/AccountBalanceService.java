package com.example.transfers.services.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;

public interface AccountBalanceService {

    /** Empty when there is no such account. */
    List<AccountBalance> findAll(String accountId);

    /** Locks in one order, by account and then currency, so two transfers in opposite directions cannot block each other. */
    List<AccountBalance> findAllForUpdate(DbTransaction tx, List<AccountBalanceId> ids);

    void save(DbTransaction tx, AccountBalance balance);
}
