package com.example.bankproxy.services.message;

import com.example.bankproxy.models.message.BankMessage;
import java.time.Instant;
import java.util.Optional;

public interface MessageService {

    /** Saves the message once, whatever is repeated, and leaves its payment as it is. */
    void save(BankMessage message);

    /** Returns when the oldest message that is not processed came. */
    Optional<Instant> findOldestUnprocessed();

    /** Changes the payments as the next messages say, all of them or none, and returns how many messages there were. */
    int processNext(int limit);
}
