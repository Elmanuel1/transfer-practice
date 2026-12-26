package com.example.ledgerreader.services.accountbalance;

import com.example.ledgerreader.models.accountbalance.AccountBalance;
import java.util.List;

public interface AccountBalanceService {

    /** Returns one balance for each currency, and none for an unknown account. */
    List<AccountBalance> findAll(String accountId, boolean withPosted);
}
