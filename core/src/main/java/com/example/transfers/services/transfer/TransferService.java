package com.example.transfers.services.transfer;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferOutcome;
import java.time.Instant;
import java.util.List;

public interface TransferService {

    /**
     * Creates the transfer of a quote: moves the money to one of our accounts, or holds it until the bank reports. With a
     * later payment date, it holds the money until that day. When the exchange rate fell by more than the limit of the
     * quote, the transfer is cancelled and no money moves. A quote gives one transfer: using it again returns that
     * transfer as it is now.
     */
    Transfer create(String quoteId, Instant now);

    /** The ids of the scheduled transfers whose payment date has come. */
    List<String> findDue(Instant now);

    /**
     * Sends a scheduled transfer, once: a second call changes nothing. It is cancelled when the exchange rate fell by more
     * than its limit.
     */
    void sendScheduled(String id);

    Transfer find(String id);

    /** Holds the row lock until the transaction ends. */
    Transfer findForUpdate(DbTransaction tx, String id);

    /** Saves the new state of a transfer and moves its money. */
    void save(DbTransaction tx, TransferOutcome<?> outcome);
}
