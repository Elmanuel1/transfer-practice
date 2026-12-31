package com.example.bankproxy.apis.message;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.models.message.UnprocessedMessage;
import com.example.bankproxy.services.message.MessageService;
import java.util.List;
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

    @Override
    public void run() {
        MessageRun run = new MessageRun(messages);
        try {
            // A message can be saved after this run has gone past its id. A later one of its payment has a higher id than this, so it
            // is for the next run, which finds both.
            long newest = messages.findNewestUnprocessed();
            List<UnprocessedMessage> batch = messages.findUnprocessed(0, newest, properties.batchSize());
            while (!batch.isEmpty() && !executor.isShutdown()) {
                batch.forEach(run::process);
                batch = messages.findUnprocessed(batch.getLast().id(), newest, properties.batchSize());
            }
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
