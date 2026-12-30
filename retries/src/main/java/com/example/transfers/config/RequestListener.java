package com.example.transfers.config;

import com.example.transfers.exception.NoAnswerException;
import io.micrometer.core.instrument.Counter;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;

/** Gives each request to the app. Spring sends the message to the next topic when this throws. */
@Slf4j
class RequestListener {

    private final RequestHandler handler;
    private final RetryTopicChain topics;
    private final Metrics metrics;

    RequestListener(RequestHandler handler, Metrics metrics) {
        this.handler = handler;
        this.topics = RetryTopicChain.of(handler);
        this.metrics = metrics;
        handler.requests().forEach(this::exhausted);
    }

    // Public, because the expression below finds no other method.
    public String topic() {
        return topics.main();
    }

    @KafkaListener(topics = "#{__listener.topic()}", groupId = "${spring.application.name}")
    void receive(
            @Payload(required = false) @Nullable WaitingRequest message,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic) {
        // A row that waits for nothing sends a message too, and a deleted row sends an empty one.
        if (message == null || message.request() == null) {
            return;
        }
        try {
            handler.handle(message.id(), message.request());
            // An Error would stop the listener, and the next instance would stop at the same message.
        } catch (RuntimeException | Error failure) {
            if (!topic.equals(topics.names().getLast())) {
                log.atDebug().addKeyValue("transfer_id", message.id()).setCause(failure).log(
                        "{} of transfer {} has no answer yet, it is tried again", message.request(), message.id());
                throw new NoAnswerException(message.request(), message.id());
            }
            exhausted(message.request()).increment();
            log.atWarn().addKeyValue("transfer_id", message.id()).setCause(failure).log(
                    "{} of transfer {} got no answer at its last try, the job asks for it from now on",
                    message.request(),
                    message.id());
        }
    }

    private Counter exhausted(String request) {
        return metrics.counter(
                "transfer.requests.exhausted", "Requests whose last try got no answer", "request", request);
    }
}
