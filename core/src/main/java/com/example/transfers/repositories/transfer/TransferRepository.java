package com.example.transfers.repositories.transfer;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.transfer.Transfer;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface TransferRepository {

    Transfer findById(String id);

    /** Holds the row lock until the transaction ends, so two changes of one transfer run one after the other. */
    Transfer findByIdForUpdate(DbTransaction tx, String id);

    Optional<Transfer> findByQuoteId(DbTransaction tx, String quoteId);

    /** Saves nothing when the quote has a transfer, and waits while another transaction saves one. */
    boolean insert(DbTransaction tx, Transfer transfer);

    /** Saves the state and the price that was used. The quote never changes. */
    void update(DbTransaction tx, Transfer transfer);

    /** The scheduled transfers with this payment date or an earlier one that wait for nothing, the oldest first. */
    List<String> findDueIds(LocalDate day);

    /** Returns the earliest payment date of the transfers that {@link #findDueIds} finds. */
    Optional<LocalDate> findOldestDueDate(LocalDate day);
}
