package com.example.transfers.repositories.transfer;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.WaitingTransfer;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface TransferRepository {

    Transfer findById(String id);

    /** Holds the row lock until the transaction ends, so two events for one transfer run one after the other. */
    Transfer findByIdForUpdate(DbTransaction tx, String id);

    Optional<Transfer> findByQuoteId(String quoteId);

    void insert(DbTransaction tx, Transfer transfer);

    /** Saves the state and the price that was used. The quote never changes. */
    void update(DbTransaction tx, Transfer transfer);

    /** The scheduled transfers with this payment date or an earlier one that wait for nothing, the oldest first. */
    List<String> findDueIds(LocalDate day);

    Optional<Instant> findOldestWaitingSince(LedgerRequest request);

    /** The earliest payment date of the transfers that {@link #findDueIds} finds. */
    Optional<LocalDate> findOldestDueDate(LocalDate day);

    /** When the oldest transfer whose bank has not said the end was sent at the latest: when its quote expired, or on its payment date. */
    Optional<Instant> findOldestAtBankSince();

    /** The transfers that have waited since before this moment, in the order of their ids, from the one after this id. */
    List<WaitingTransfer> findWaiting(Instant since, String afterId, int size);

    /** How many wait for this request since before the moment that counts for it. Taking the money can last longer than a result. */
    int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore);
}
