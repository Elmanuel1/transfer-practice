package com.example.ledger.services.account;

import com.example.ledger.models.ledger.OutsideAccount;
import com.example.transfers.database.DbTransaction;
import java.util.Map;
import java.util.Set;

public interface AccountService {

    /** The ids of the wanted accounts. One that does not exist is opened if it is in toOpen, and is left out if not. */
    Map<OutsideAccount, String> findOrOpen(DbTransaction tx, Set<OutsideAccount> wanted, Set<OutsideAccount> toOpen);
}
