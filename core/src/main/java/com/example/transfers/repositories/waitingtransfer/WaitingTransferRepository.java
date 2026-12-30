package com.example.transfers.repositories.waitingtransfer;

import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Finds the transfers that wait for an answer of the ledger. They are rows of the same table as every transfer. */
public interface WaitingTransferRepository {

    /** The request is one to the ledger or to a bank. */
    Optional<Instant> findOldestWaitingSince(String request);

    /** The transfers that have waited since before this moment, in the order of their ids, from the one after this id. */
    List<WaitingTransfer> findWaiting(Instant since, String afterId, int size);

    /** How many wait for this request since before the moment that counts for it. Taking the money can last longer than a result. */
    int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore);
}
