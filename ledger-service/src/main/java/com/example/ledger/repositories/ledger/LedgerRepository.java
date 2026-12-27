package com.example.ledger.repositories.ledger;

import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.PaymentHistory;
import com.example.ledger.models.ledger.RefusedPayment;
import com.example.transfers.database.DbTransaction;
import java.util.List;
import java.util.Set;

public interface LedgerRepository {

    PaymentHistory findByClientIds(Set<ClientId> clientIds);

    /** Each with its debit and its credit. */
    void insertTransactions(DbTransaction tx, List<LedgerTransaction> transactions);

    void insertRefusals(DbTransaction tx, List<RefusedPayment> refusals);

    /**
     * Writes to the log of the database, and to no table. PostgreSQL waits for the standby only at the end of a transaction that
     * wrote something. So what an earlier transaction saved is on the standby too when this one ends.
     */
    void insertMark(DbTransaction tx);
}
