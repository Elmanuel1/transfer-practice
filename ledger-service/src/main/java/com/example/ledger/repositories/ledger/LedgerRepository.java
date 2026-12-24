package com.example.ledger.repositories.ledger;

import com.example.ledger.models.step.RefusalReason;
import com.example.ledger.models.step.Step;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.ledger.LedgerTransaction;
import java.util.List;
import java.util.Optional;

public interface LedgerRepository {

    List<LedgerTransaction> findAllByIds(List<String> ids);

    Optional<RefusalReason> findRefusalByIds(List<String> ids);

    void insertAll(DbTransaction tx, List<LedgerTransaction> transactions);

    void insertRefusal(DbTransaction tx, Step step, RefusalReason reason);
}
