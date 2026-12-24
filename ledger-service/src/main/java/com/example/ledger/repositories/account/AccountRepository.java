package com.example.ledger.repositories.account;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.Set;

public interface AccountRepository {

    /** Which of these are accounts of our own, in their own currency. */
    Set<AccountBalanceId> findOurOwn(Set<AccountBalanceId> ids);
}
