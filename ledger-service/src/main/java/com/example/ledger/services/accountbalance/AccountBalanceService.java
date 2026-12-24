package com.example.ledger.services.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;

public interface AccountBalanceService {

    /** The balances of the customers among these, not locked. Leaves out an id that has no balance. */
    List<AccountBalance> findAll(Set<AccountBalanceId> ids);

    /** Throws when one of them is no longer what it was before. */
    void saveAll(DbTransaction tx, List<BalanceChange> changes);

    /** Locks them, and throws when one of them is not what is expected. */
    void requireUnchanged(DbTransaction tx, List<AccountBalance> expected);
}
