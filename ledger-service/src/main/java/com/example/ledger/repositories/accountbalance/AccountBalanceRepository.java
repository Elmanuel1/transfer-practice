package com.example.ledger.repositories.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.DbTransaction;
import com.example.ledger.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;

public interface AccountBalanceRepository {

    /** Leaves out an id that has no balance. */
    List<AccountBalance> findAllByIds(Set<AccountBalanceId> ids);

    /** Updates only those that are still what they were before, and returns how many that is. */
    int updateAll(DbTransaction tx, List<BalanceChange> changes);
}
