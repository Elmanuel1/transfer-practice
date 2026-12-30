package com.example.transfers.config;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.retrytopic.RetryTopicConfiguration;
import org.springframework.kafka.retrytopic.RetryTopicConfigurationBuilder;
import org.springframework.kafka.retrytopic.SameIntervalTopicReuseStrategy;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;

/** One topic for each delay, so a request that waits does not hold up the others. */
record RetryTopicChain(String main, List<Duration> delays) {

    static RetryTopicChain of(RequestHandler handler) {
        return new RetryTopicChain(handler.topic(), handler.delays());
    }

    /** The main topic first, then the topics for the retries, as Spring names them. */
    List<String> names() {
        return Stream.concat(
                        Stream.of(main),
                        IntStream.range(0, delays.size()).mapToObj(retry -> main + "-retry-" + retry))
                .toList();
    }

    // No topic for failed messages: the row still waits, so the job that asks finds it.
    RetryTopicConfiguration toConfiguration(KafkaTemplate<?, ?> kafka) {
        BackOff waits = () -> {
            var next = delays.iterator();
            return () -> next.hasNext() ? next.next().toMillis() : BackOffExecution.STOP;
        };
        return RetryTopicConfigurationBuilder.newInstance()
                .includeTopic(main)
                .maxAttempts(names().size())
                .customBackoff(waits)
                .suffixTopicsWithIndexValues()
                .sameIntervalTopicReuseStrategy(SameIntervalTopicReuseStrategy.MULTIPLE_TOPICS)
                .doNotAutoCreateRetryTopics()
                .doNotConfigureDlt()
                .create(kafka);
    }
}
