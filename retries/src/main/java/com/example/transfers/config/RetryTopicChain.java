package com.example.transfers.config;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;

/** One topic for each delay, so a request that waits does not hold up the others. */
record RetryTopicChain(String main, List<Duration> delays) {

    /** The main topic first, then the topics for the retries, as Spring names them. */
    List<String> names() {
        return Stream.concat(
                        Stream.of(main),
                        IntStream.range(0, delays.size()).mapToObj(retry -> main + "-retry-" + retry))
                .toList();
    }

    BackOff backOff() {
        return () -> {
            var next = delays.iterator();
            return () -> next.hasNext() ? next.next().toMillis() : BackOffExecution.STOP;
        };
    }
}
