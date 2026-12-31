package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.UnprocessedMessage;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.database.DbTransaction;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Keeps the messages that a bank sends by itself, until each has changed its payment. */
public interface MessageRepository {

    /** Returns false for a message that is saved already, and then the end of the transaction waits until the standby has it. */
    boolean insert(DbTransaction tx, BankMessage message);

    /** Returns the id of the newest one that is not processed, or 0 when there is none. */
    long findNewestUnprocessed();

    /** Returns the oldest ones after the first id, and up to the second, that are not processed. */
    List<UnprocessedMessage> findUnprocessed(long afterId, long newestId, int limit);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Marks the message as processed and returns it, or nothing when another instance has it or had it. */
    Optional<BankMessage> updateProcessedSkipLocked(DbTransaction tx, long id);

    /** Returns the bank's code in the last processed message that said that the payment failed. */
    Optional<String> findLastFailure(PaymentId paymentId);
}
