package com.example.transfers.services.account;

import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.transfers.models.account.Account;
import java.util.List;

/** Asks the ledger for the money, so never call it while a database transaction is open. */
public interface AccountService {

    /** With the available balances only. */
    Account find(String id);

    /** With the posted balances too, which takes the ledger longer. */
    Account findWithPosted(String id);

    /** The whole statement, newest first. */
    List<LedgerEntry> findEntries(String id);
}
