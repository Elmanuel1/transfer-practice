package com.example.ledger.services.accountbalance;

import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;

/** The writer's thread is the only one that may use it, because the cache is not made for more. */
public interface AccountBalanceService {

    /** Reads only those that are not in the cache, and locks none. Leaves out an id that has no balance. */
    List<AccountBalance> findAll(Set<AccountBalanceId> ids);

    /** Throws when one of them is no longer what it was before. */
    void saveAll(DbTransaction tx, List<BalanceChange> changes);

    /** Locks them, and throws when one of them is not what is expected. */
    void requireUnchanged(DbTransaction tx, List<AccountBalance> expected);

    /** Only for balances that are committed. */
    void updateCache(List<AccountBalance> committed);

    void clearCache();
}
