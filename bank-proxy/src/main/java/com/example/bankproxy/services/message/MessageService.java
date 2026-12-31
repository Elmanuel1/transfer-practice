package com.example.bankproxy.services.message;

import com.example.bankproxy.models.message.BankMessage;
import com.example.bankproxy.models.message.UnprocessedMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MessageService {

    /** Saves the message once, whatever is repeated, and leaves its payment as it is. */
    void save(BankMessage message);

    /** Returns the id of the newest message that is not processed, or 0 when there is none. */
    long findNewestUnprocessed();

    /** Returns the oldest messages after the first id, and up to the second, that are not processed. */
    List<UnprocessedMessage> findUnprocessed(long afterId, long newestId, int limit);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Changes the payment as the message says, and returns false when another instance does that or did it. */
    boolean process(long id);
}
