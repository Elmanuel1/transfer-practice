package com.example.ledger.services.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;

public interface AccountBalanceService {

    /** The balances of the customers among these, locked. Throws when an id is neither a balance nor an account of our own. */
    List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids);

    void saveAll(DbTransaction tx, List<AccountBalance> balances);
}
