package com.example.ledger.apis.ledger;

import com.example.ledger.apis.ledger.LedgerQueue.Open;
import com.example.ledger.database.WriterConnection;
import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.services.ledger.LedgerService;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/** Waits for the lock, and then saves all that waits together, again and again. */
@Slf4j
@Component
@RequiredArgsConstructor
class LedgerWriter {

    private static final Duration CHECK_CONNECTION = Duration.ofSeconds(1);

    private final WriterConnection connection;
    private final LedgerQueue queue;
    private final LedgerService ledger;

    /** Returns when this copy is not the writer any more. */
    void writeWhileLocked() throws InterruptedException {
        // They close in the opposite order: first nobody can join the queue, and then another copy can have the lock.
        try (WriterLock lock = connection.waitForLock();
                Open _ = queue.open()) {
            log.info("This copy is the writer");
            while (true) {
                WaitingGroup group = queue.takeGroup(CHECK_CONNECTION);
                if (group.isEmpty()) {
                    lock.requireHeld();
                    continue;
                }
                group.saveWith(ledger, lock);
            }
        } catch (WriterLockLostException | DataAccessException lost) {
            log.warn("This copy is not the writer, and connects again", lost);
        }
    }
}
