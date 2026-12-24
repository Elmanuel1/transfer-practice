package com.example.ledger.apis.ledger;

import com.example.ledger.config.AppStop;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/** Runs the writer in one thread, from the start of the app until its end. */
@Slf4j
@Component
@RequiredArgsConstructor
class WriterThread implements SmartLifecycle {

    private static final Duration CONNECT_AGAIN = Duration.ofSeconds(1);

    // More than the watchdog of the connection needs.
    private static final Duration LAST_SAVE = Duration.ofSeconds(15);

    private final LedgerWriter writer;
    private final AppStop app;

    private volatile @Nullable Thread thread;
    private volatile boolean stopping;

    @Override
    public void start() {
        stopping = false;
        thread = Thread.ofPlatform().name("ledger-writer").start(() -> {
            try {
                while (true) {
                    writer.writeWhileLocked();
                    Thread.sleep(CONNECT_AGAIN);
                }
            } catch (InterruptedException | RuntimeException | Error ended) {
                if (stopping) {
                    log.info("Stopped writing: {}", ended.toString());
                    return;
                }
                // With the lock and no thread, this copy would save nothing, and the spare could not either.
                try {
                    log.error("The thread that saves has ended, so the app stops", ended);
                } finally {
                    // Also when there is no memory left to write the log.
                    app.stop();
                }
            }
        });
    }

    @Override
    public void stop() {
        stopping = true;
        Thread running = thread;
        if (running == null) {
            return;
        }
        running.interrupt();
        try {
            if (!running.join(LAST_SAVE)) {
                log.error("The last save did not end in {}, so the app stops without it", LAST_SAVE);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        Thread current = thread;
        return current != null && current.isAlive();
    }

    /** Stops after the server, which takes no more calls and waits until those that it has are answered. */
    @Override
    public int getPhase() {
        return Integer.MAX_VALUE - 1;
    }
}
