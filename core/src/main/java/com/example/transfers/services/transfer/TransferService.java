package com.example.transfers.services.transfer;

import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.LedgerDidNotAnswerException;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.services.waitingtransfer.WaitingTransferService;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.List;
import java.util.Optional;

public interface TransferService {

    /**
     * Creates the transfer of a quote, or returns the one that it gave before, as it is now. The clock is read once the
     * quote is locked, so a request that waited until the quote had expired is refused.
     */
    Transfer create(String quoteId, InstantSource clock);

    /** The ids of the scheduled transfers whose payment date has come, and that wait for nothing. */
    List<String> findDue(Instant now);

    /**
     * Decides what happens to a scheduled transfer on its day, once: a second call changes nothing. A bank gets it now.
     * Inside, or when the exchange rate fell by more than its limit, it waits, and {@link #carryOut} moves its money.
     */
    void sendScheduled(String id, Instant now);

    /**
     * Saves that the customer wants to cancel, and returns the transfer as it is then. It decides from the transfer alone and
     * calls nobody: when money has to go back, it waits, and {@link #carryOut} moves it.
     */
    Transfer cancel(String id, Instant now);

    /**
     * Asks the ledger for what a transfer waits for, and returns the request that got its final answer. A first request
     * younger than minAge is left to the call that made it, and one older than maxAge to {@link WaitingTransferService#confirm}.
     *
     * @throws LedgerDidNotAnswerException when the ledger has to be asked again
     */
    Optional<WaitingTransfer> carryOut(String id, Duration minAge, Duration maxAge, Instant now);

    /**
     * Saves an answer of the ledger if the transfer still waits for the same request, and returns what the transfer became.
     * One that the ledger does not have is saved again as it is, so that transfer-consumer gets a new message.
     */
    Optional<Transfer> saveResult(WaitingTransfer asked, LedgerResult result, Instant closeBefore, Instant now);

    /** Returns since when the oldest scheduled transfer that is not sent yet has been due: the start of its payment date. */
    Optional<Instant> findOldestDueSince(Instant now);

    Transfer find(String id);

    /** Holds the row lock until the transaction ends. */
    Transfer findForUpdate(DbTransaction tx, String id);

    /** Saves the new state of a transfer. When it waits for the ledger now, {@link #carryOut} moves its money. */
    void update(DbTransaction tx, Transfer transfer);
}
