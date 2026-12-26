package com.example.ledgerreader.repositories.accountbalance;

import com.example.ledgerreader.models.accountbalance.AccountBalance;
import java.util.List;

public interface AccountBalanceRepository {

    List<AccountBalance> findAll(String accountId);

    /** Reads all entries of the account, and is refused when too many of these run already. */
    List<AccountBalance> findAllWithPosted(String accountId);
}
