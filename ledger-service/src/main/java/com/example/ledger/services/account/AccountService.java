package com.example.ledger.services.account;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.Set;

public interface AccountService {

    /** Throws when one of these is not an account of our own, or is in another currency. */
    void requireOurOwn(Set<AccountBalanceId> ids);
}
