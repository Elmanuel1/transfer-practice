package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.UnprocessedMessage;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Keeps the messages that a bank sends by itself, until each has changed its payment. */
public interface MessageRepository {

    /** Returns false for a message that is saved already, and then the end of the transaction waits until the standby has it. */
    boolean insert(DbTransaction tx, BankMessage message);

    /** Returns the oldest ones after this id that are not processed. */
    List<UnprocessedMessage> findUnprocessed(long afterId, int limit);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Marks the message as processed and returns it, or nothing when another instance has it or had it. */
    Optional<BankMessage> updateProcessedSkipLocked(DbTransaction tx, long id);
}
