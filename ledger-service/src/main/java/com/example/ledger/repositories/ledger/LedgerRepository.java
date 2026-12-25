package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.LedgerRecords;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.RefusedTransaction;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import java.util.Set;

public interface LedgerRepository {

    LedgerRecords findByTransferIds(Set<String> transferIds);

    void insertTransactions(DbTransaction tx, List<LedgerTransaction> transactions);

    void insertRefusals(DbTransaction tx, List<RefusedTransaction> refusals);

    /**
     * Writes to the log of the database, and to no table. PostgreSQL waits for the standby only at the end of a transaction that
     * wrote something. So what an earlier transaction saved is on the standby too when this one ends.
     */
    void insertMark(DbTransaction tx);
}
