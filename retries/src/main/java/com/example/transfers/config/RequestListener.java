package com.example.transfers.config;

import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;

/** Gives each request to the app. Spring sends the message to the next topic when this throws. */
@Slf4j
@RequiredArgsConstructor
class RequestListener {

    private final RequestHandler handler;
    private final List<String> topics;
    private final Metrics metrics;

    @KafkaListener(topics = "#{requestTopics.main()}", groupId = "${spring.application.name}")
    void receive(
            @Payload(required = false) @Nullable WaitingRequest message,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        // A transfer that waits for nothing sends a message too, and a deleted row sends an empty one.
        if (message == null || message.waitingFor() == null) {
            return;
        }
        try {
            handler.handle(message.id());
        } catch (RuntimeException exception) {
            if (!topic.equals(topics.getLast())) {
                log.atInfo().addKeyValue("transfer_id", message.id()).setCause(exception).log(
                        "{} of transfer {} has no answer yet, it is tried again", message.waitingFor(), message.id());
                throw exception;
            }
            metrics.counter(
                            "transfer.requests.exhausted",
                            "Requests whose last try got no answer",
                            "request",
                            message.waitingFor())
                    .increment();
            log.atWarn().addKeyValue("transfer_id", message.id()).setCause(exception).log(
                    "{} of transfer {} got no answer at its last try, the job asks for it from now on",
                    message.waitingFor(),
                    message.id());
        }
    }
}
