package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Keeps the messages that a bank sends by itself, until each has changed its payment. */
public interface MessageRepository {

    /** Returns false for a message that is saved already, and then the end of the transaction waits until the standby has it. */
    boolean insert(DbTransaction tx, BankMessage message);

    /** Returns the oldest ones that are not processed, and of each payment only the first, so that its messages keep their order. */
    List<Long> findUnprocessed(int limit);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Marks the message as processed and returns it, or nothing when another instance has it or had it. */
    Optional<BankMessage> updateProcessedSkipLocked(DbTransaction tx, long id);
}
