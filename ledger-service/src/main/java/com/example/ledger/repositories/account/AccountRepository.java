package com.example.ledger.repositories.account;

import com.example.ledger.models.ledger.OutsideAccount;
import com.example.transfers.database.DbTransaction;
import java.util.Map;
import java.util.Set;

public interface AccountRepository {

    /** The ids of those that have an account. */
    Map<OutsideAccount, String> findIds(Set<OutsideAccount> accounts);

    /** Leaves out one that another instance has inserted since. */
    void insertAll(DbTransaction tx, Set<OutsideAccount> accounts);
}
