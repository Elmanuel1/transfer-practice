package com.example.transfers.services.account;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.account.BalanceId;
import java.util.List;

public interface AccountService {

    Account find(String id);

    /** Locks in one order, by account and then currency, so two transfers in opposite directions cannot block each other. */
    List<Balance> findBalancesForUpdate(DbTransaction tx, List<BalanceId> ids);

    void save(DbTransaction tx, Balance balance);
}
