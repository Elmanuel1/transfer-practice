package com.example.ledgerreader.repositories.ledger;

import com.example.ledgerreader.models.ledger.LedgerEntry;
import java.util.List;

public interface LedgerRepository {

    /** Finds the newest entries with a lower id than the given one, newest first. */
    List<LedgerEntry> findEntriesBefore(String accountId, long entryId, int limit);
}
