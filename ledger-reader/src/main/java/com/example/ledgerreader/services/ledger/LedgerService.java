package com.example.ledgerreader.services.ledger;

import com.example.ledgerreader.models.ledger.LedgerEntry;
import java.util.List;

public interface LedgerService {

    /** Returns one page of entries that are older than the given one, newest first. */
    List<LedgerEntry> findEntriesBefore(String accountId, long entryId);
}
