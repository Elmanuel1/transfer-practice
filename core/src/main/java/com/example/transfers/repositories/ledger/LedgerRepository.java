package com.example.transfers.repositories.ledger;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.PostedEntry;
import java.util.List;

public interface LedgerRepository {

    /** Keeps the order of the list: a transaction must come after the one it resolves. */
    void insertAll(DbTransaction tx, List<LedgerTransaction> transactions);

    /** Leaves out holds and cancelled holds, which never change the posted balance. */
    List<PostedEntry> findPostedByAccountIdNewestFirst(String accountId);
}
