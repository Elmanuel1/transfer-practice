package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.LedgerTransactions;
import com.example.transfers.database.DbTransaction;
import com.example.ledger.models.ledger.LedgerTransaction;
import java.util.List;
import java.util.Optional;

public interface LedgerRepository {

    /** Also locks a transfer that has nothing yet, so the requests of one transfer take turns until each commits. */
    List<LedgerTransaction> findAllByTransferIdForUpdate(DbTransaction tx, String transferId);

    /** Only the first request of a transfer can be refused, and then the whole transfer is. */
    Optional<RefusalReason> findRefusalByTransferId(String transferId);

    void insertAll(DbTransaction tx, LedgerTransactions transactions);

    void insertRefusal(DbTransaction tx, LedgerTransactions refused, RefusalReason reason);
}
