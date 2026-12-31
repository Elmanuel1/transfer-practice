package com.example.bankproxy.services.message;

import com.example.bankproxy.models.message.BankMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MessageService {

    /** Saves the message, and leaves its payment as it is. The same message again changes nothing. */
    void save(BankMessage message);

    /** Returns the oldest messages that can be processed now, and of each payment only the first. */
    List<Long> findUnprocessed(int limit);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Changes the payment as the message says. False when another instance does that, or did it. */
    boolean process(long id);
}
