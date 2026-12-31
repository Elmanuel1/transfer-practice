package com.example.bankproxy.repositories.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.payment.PaymentId;
import com.example.transfers.database.DbTransaction;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Keeps the messages that a bank sends by itself, until each has changed its payment. */
public interface MessageRepository {

    /** Returns false for a message that is saved already, and then the end of the transaction waits until the standby has it. */
    boolean insert(DbTransaction tx, BankMessage message);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Keeps a message that failed from being claimed for this long. */
    void saveNextTry(DbTransaction tx, String messageId, Duration after);

    /** Takes the oldest messages that no other instance has and that are not set aside, marks them as processed, and returns them by payment, the oldest first. */
    List<BankMessage> claimNextMessages(DbTransaction tx, int limit);

    /** Returns the bank's code in the last message that said that the payment failed. */
    Optional<String> findLastFailure(PaymentId paymentId);
}
