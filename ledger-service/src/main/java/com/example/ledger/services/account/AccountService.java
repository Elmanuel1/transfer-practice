package com.example.ledger.services.account;

import com.example.ledger.models.ledger.OutsideAccount;
import com.example.transfers.database.DbTransaction;
import java.util.Map;
import java.util.Set;

public interface AccountService {

    /** The id of each, which gets an account now when it has none. */
    Map<OutsideAccount, String> openAll(DbTransaction tx, Set<OutsideAccount> accounts);
}
