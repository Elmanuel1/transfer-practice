package com.example.transfers.services.transfer;

import com.example.ledgerclient.exception.LedgerUnavailableException;
import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.LedgerDidNotAnswerException;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public interface TransferService {

    /**
     * Creates the transfer of a quote, and takes the money from the sender. It goes to one of our accounts, or is in
     * transit until the bank reports or the payment date comes. A quote gives one transfer: using it again returns that
     * transfer as it is now, also when it was refused. The transfer is saved before the ledger is asked. Without an answer
     * in time it is returned waiting, and {@link #carryOut} asks again later.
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
     * Asks the ledger for what a transfer waits for. Asking twice is safe: the ledger does it once. Returns the request that
     * got its answer, or nothing when the transfer did not wait, or when the ledger cannot do it and a repeat would not help.
     * A first request must be at least minAge old, so that the call that made it can carry it out itself. One that is older
     * than maxAge is left to {@link #confirm}.
     *
     * @throws LedgerDidNotAnswerException when the ledger has to be asked again
     */
    Optional<WaitingTransfer> carryOut(String id, Duration minAge, Duration maxAge, Instant now);

    /** The transfers that have waited since before this moment, in the order of their ids, from the one after this id. */
    List<WaitingTransfer> findWaiting(Instant since, String afterId, int size);

    /**
     * Asks what the ledger has for these transfers, and returns its answer for each transfer id. It closes a first request from
     * before closeBefore that it does not have: that one can never take money any more.
     *
     * @throws LedgerUnavailableException when the ledger does not answer
     */
    Map<String, LedgerAnswer> confirm(List<WaitingTransfer> waiting, Instant closeBefore);

    /**
     * Saves an answer of {@link #confirm}, if the transfer still waits for the same request. When the ledger does not have the
     * request, the transfer is saved again as it is, so that transfer-consumer gets a new message. Returns what the transfer
     * became, or nothing when it keeps waiting.
     */
    Optional<Transfer> saveAnswer(WaitingTransfer asked, LedgerAnswer answer, Instant now);

    /** How many wait for this request since before the moment that counts for it. */
    int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore);

    /** Since when the transfer that waits longest for this request does so. */
    Optional<Instant> findOldestWaitingSince(LedgerRequest request);

    Transfer find(String id);

    /** Holds the row lock until the transaction ends. */
    Transfer findForUpdate(DbTransaction tx, String id);

    /** Saves the new state of a transfer. When it waits for the ledger now, {@link #carryOut} moves its money. */
    void update(DbTransaction tx, Transfer transfer);
}
