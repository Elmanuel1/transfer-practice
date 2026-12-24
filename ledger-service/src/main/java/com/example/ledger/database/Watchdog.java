package com.example.ledger.database;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Cuts the connection when a save takes too long. The time limit of the driver is for answers only, and sending to a
 * machine that is gone could otherwise take 15 minutes.
 */
@Slf4j
final class Watchdog implements AutoCloseable {

    interface Watch extends AutoCloseable {
        @Override
        void close();
    }

    private static final Duration LONGEST_SAVE = Duration.ofSeconds(10);

    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("ledger-watchdog").daemon().factory());

    Watch watch(Connection connection, String name) {
        Cut cut = new Cut(connection, name);
        ScheduledFuture<?> planned = timer.schedule(cut, LONGEST_SAVE.toMillis(), TimeUnit.MILLISECONDS);
        return () -> {
            planned.cancel(false);
            cut.saveEnded();
        };
    }

    @Override
    public void close() {
        timer.shutdownNow();
    }

    /** Belongs to one save. Once that has ended, the connection may be in use for the next one, so it is not cut any more. */
    @RequiredArgsConstructor
    private static final class Cut implements Runnable {

        private final Connection connection;
        private final String name;
        private boolean ended;

        @Override
        public synchronized void run() {
            if (ended) {
                return;
            }
            try {
                CutSocketFactory.cut(name);
                connection.abort(Runnable::run);
                log.error("A save took longer than {}, so its connection was cut", LONGEST_SAVE);
            } catch (IOException | SQLException failed) {
                log.error("The connection was not cut", failed);
            }
        }

        synchronized void saveEnded() {
            ended = true;
        }
    }
}
