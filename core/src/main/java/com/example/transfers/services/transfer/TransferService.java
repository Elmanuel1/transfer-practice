package com.example.transfers.services.transfer;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface TransferService {

    /**
     * Creates the transfer of a quote: moves the money to one of our accounts, or holds it until the bank reports. With a
     * later payment date, it holds the money until that day. A quote gives one transfer: using it again returns that
     * transfer as it is now, also when it was refused. The transfer is saved before its money moves, so after an error it
     * can exist, and {@link #carryOut} moves its money later.
     */
    Transfer create(String quoteId, Instant now);

    /** The ids of the scheduled transfers whose payment date has come, and that wait for nothing. */
    List<String> findDue(Instant now);

    /**
     * Decides what happens to a scheduled transfer on its day, once: a second call changes nothing. A bank gets it now.
     * Inside, or when the exchange rate fell by more than its limit, it waits, and {@link #carryOut} moves its money.
     */
    void sendScheduled(String id, Instant now);

    /**
     * Asks the ledger for what a transfer waits for, once: a second call finds that it is done. Returns the request that got
     * its answer, or nothing when the transfer did not wait. A first request must be at least minAge old, so that the
     * call that made it can carry it out itself.
     */
    Optional<WaitingTransfer> carryOut(String id, Duration minAge, Instant now);

    /** Since when the transfer that waits longest for this request does so. */
    Optional<Instant> findOldestWaitingSince(LedgerRequest request);

    Transfer find(String id);

    /** Holds the row lock until the transaction ends. */
    Transfer findForUpdate(DbTransaction tx, String id);

    /** Saves the new state of a transfer. When it waits for the ledger now, {@link #carryOut} moves its money. */
    void update(DbTransaction tx, Transfer transfer);
}
