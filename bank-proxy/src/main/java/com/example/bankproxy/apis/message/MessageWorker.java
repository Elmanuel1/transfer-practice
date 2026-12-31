package com.example.bankproxy.apis.message;

import com.example.bankproxy.config.BankProxyProperties;
import com.example.bankproxy.exception.MessageFailedException;
import com.example.bankproxy.services.message.MessageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Processes the saved messages of the bank, batch after batch, until one is not full, and goes on after one that fails. */
@Slf4j
@Component
@RequiredArgsConstructor
class MessageWorker {

    private final MessageService messageService;
    private final BankProxyProperties properties;
    private volatile boolean isStopping;

    @Scheduled(fixedDelayString = "${bank-proxy.poll-every}")
    void processMessages() {
        try {
            boolean isMore;
            do {
                isMore = true;
                try {
                    isMore = messageService.processNext(properties.batchSize()) == properties.batchSize();
                } catch (MessageFailedException failed) {
                    log.warn("Could not process the messages of the bank. They are tried again", failed);
                    messageService.setAside(failed.messageId());
                }
            } while (isMore && !isStopping);
        } catch (RuntimeException failed) {
            log.warn("Could not process the messages of the bank. They are tried again", failed);
        }
    }

    @EventListener(ContextClosedEvent.class)
    void stop() {
        isStopping = true;
    }
}
