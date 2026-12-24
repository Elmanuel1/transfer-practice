package com.example.ledger.repositories.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;

public interface AccountBalanceRepository {

    /**
     * Locks in one order, by account and then currency, so two steps cannot block each other. Leaves out an id that has
     * no balance.
     */
    List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids);

    /** Which of these are accounts of our own, whose balance is not stored. */
    Set<String> findOurOwnAccountIds(Set<String> accountIds);

    void updateAll(DbTransaction tx, List<AccountBalance> balances);
}
