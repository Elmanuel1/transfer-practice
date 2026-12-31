package com.example.transfers.services.waitingtransfer;

import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Finds the transfers that wait for the ledger, and asks what it has for them. It changes no transfer. */
public interface WaitingTransferService {

    /** The transfers that have waited since before this moment, in the order of their ids, from the one after this id. */
    List<WaitingTransfer> findWaiting(Instant since, String afterId, int size);

    /**
     * Asks what the ledger has for these transfers, and returns its answer for each transfer id. It closes a first request from
     * before closeBefore that it does not have: that one can never take money any more.
     *
     * @throws LedgerUnavailableException when the ledger does not answer
     */
    Map<String, LedgerResult> confirm(List<WaitingTransfer> waiting, Instant closeBefore);

    /** How many wait for this request since before the moment that counts for it. */
    int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore);

    /** Since when the transfer that waits longest for this request to the ledger or to a bank does so. */
    Optional<Instant> findOldestWaitingSince(String request);
}
