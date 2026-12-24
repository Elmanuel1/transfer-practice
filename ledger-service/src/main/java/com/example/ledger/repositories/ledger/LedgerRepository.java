package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.LedgerRecords;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.RefusedTransaction;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import java.util.Set;

public interface LedgerRepository {

    LedgerRecords findByTransferIds(Set<String> transferIds);

    /** Also locks a transfer that has nothing yet, so the requests of one transfer take turns until each commits. */
    LedgerRecords findByTransferIdsForUpdate(DbTransaction tx, Set<String> transferIds);

    void insertTransactions(DbTransaction tx, List<LedgerTransaction> transactions);

    void insertRefusals(DbTransaction tx, List<RefusedTransaction> refusals);
}
