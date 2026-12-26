package com.example.ledgerreader.repositories.accountbalance;

import com.example.ledgerreader.models.accountbalance.AccountBalance;
import java.util.List;

public interface AccountBalanceRepository {

    List<AccountBalance> findAll(String accountId);

    /** Reads all entries of the account, so only a few of these run at a time. One more is refused. */
    List<AccountBalance> findAllWithPosted(String accountId);
}
