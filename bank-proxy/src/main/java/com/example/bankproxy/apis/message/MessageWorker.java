package com.example.bankproxy.apis.message;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.services.message.MessageService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Processes the saved messages in the background, so the bank gets its answer without waiting for that. */
@Slf4j
@Component
@RequiredArgsConstructor
class MessageWorker implements Runnable, DisposableBean {

    private final MessageService messages;
    private final BankProxyProperties properties;
    // One more run can wait: it finds all messages that were saved until it starts, so further ones are not needed.
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            1, 1, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), Thread.ofVirtual().factory(), new ThreadPoolExecutor.DiscardPolicy());

    /** Starts a look for messages, which also finds those that failed and those of an instance that stopped. */
    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void start() {
        executor.execute(this);
    }

    // A message that keeps failing holds up only the later ones of its payment. So this ends once a whole batch changes nothing.
    @Override
    public void run() {
        try {
            boolean isAnyProcessed;
            do {
                isAnyProcessed = false;
                for (long id : messages.findUnprocessed(properties.batchSize())) {
                    try {
                        isAnyProcessed |= messages.process(id);
                    } catch (RuntimeException failed) {
                        log.warn("Could not process message {} of the bank. It is tried again", id, failed);
                    }
                }
            } while (isAnyProcessed && !executor.isShutdown());
        } catch (RuntimeException failed) {
            log.warn("Could not look for messages of the bank. It is tried again", failed);
        }
    }

    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(properties.claimFor().toNanos(), TimeUnit.NANOSECONDS)) {
            log.warn("The app stops with messages of the bank that are not processed. Another instance processes them");
        }
    }
}
