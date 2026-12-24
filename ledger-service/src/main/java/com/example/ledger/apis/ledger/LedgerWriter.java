package com.example.ledger.apis.ledger;

import com.example.ledger.config.WriterSizes;
import com.example.ledger.database.WriterConnection;
import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.models.accountbalance.CachedBalances;
import com.example.ledger.services.ledger.LedgerService;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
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
    private final WriterSizes sizes;

    /** Returns when this copy is not the writer any more. Spring then calls it again, also after an error. */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.SECONDS)
    void writeWhileLocked() {
        // They close in the opposite order: first nobody can join the queue, and then another copy can have the lock.
        try (WriterLock lock = connection.waitForLock();
                LedgerQueue _ = queue.open()) {
            log.info("This copy is the writer");
            CachedBalances cached = new CachedBalances(sizes.cachedBalances());
            while (true) {
                WaitingBatch batch = queue.takeBatch(CHECK_CONNECTION);
                if (batch.isEmpty()) {
                    lock.requireHeld();
                    continue;
                }
                batch.saveWith(ledger, lock, cached);
            }
        } catch (WriterLockLostException | DataAccessException lost) {
            log.warn("This copy is not the writer, and connects again", lost);
        } catch (InterruptedException _) {
            log.info("The app stops, so this copy writes no more");
        }
    }
}
