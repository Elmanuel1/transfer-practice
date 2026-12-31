package com.example.ledger.apis.ledger;

import com.example.ledger.database.WriterConnection;
import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.ledger.services.ledger.LedgerService;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Waits for the lock, and then saves batch after batch for as long as it has it. */
@Slf4j
@Component
@RequiredArgsConstructor
class LedgerWriter {

    private static final Duration POLL_TIMEOUT = Duration.ofSeconds(1);

    private final WriterConnection connection;
    private final LedgerQueue queue;
    private final LedgerService ledgerService;
    private final AccountBalanceService accountBalanceService;
    private final LedgerMetrics metrics;

    /** Returns when this instance is not the writer any more. Spring then calls it again, also after an error. */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.SECONDS)
    void run() {
        // They close in the opposite order: first nobody can join the queue, and then another instance can have the lock.
        try (WriterLock lock = connection.waitForLock();
                LedgerQueue _ = queue.open()) {
            log.info("This instance is the writer");
            // Another instance can have changed them since this one was the writer.
            accountBalanceService.clearCache();
            while (lock.isHeld()) {
                RequestBatch batch = queue.poll(POLL_TIMEOUT);
                if (!batch.isEmpty()) {
                    batch.save(ledgerService, lock, metrics);
                }
            }
            log.warn("This instance is not the writer any more: its connection is lost. It connects again");
        } catch (WriterLockLostException lost) {
            log.warn("This instance is not the writer any more: another connection has the writer lock. It waits for the lock again", lost);
        } catch (DataAccessException failed) {
            log.warn("This instance is not the writer: its connection failed. It connects again", failed);
        } catch (InterruptedException _) {
            log.info("The app stops, so this instance writes no more");
        }
    }
}
