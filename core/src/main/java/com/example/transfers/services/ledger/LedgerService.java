package com.example.transfers.services.ledger;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.ledger.LedgerAnswer;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.PostedEntry;
import java.util.List;

public interface LedgerService {

    /**
     * The only way a balance changes: the entries and the balances they explain are saved together. They are the
     * balances of the customers in the entries, locked in this transaction. With too little money, nothing is saved.
     */
    LedgerAnswer record(DbTransaction tx, List<AccountBalance> locked, List<LedgerTransaction> transactions);

    List<PostedEntry> findPosted(String accountId);
}
