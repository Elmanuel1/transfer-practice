package com.example.transfers.config;

import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Reports how long each request waited for its final answer. */
public class RequestDurations {

    private final Map<String, Timer> durations;

    /** The names of the requests, each with whether it is the first of its transfer. */
    public RequestDurations(Metrics metrics, Map<String, Boolean> requests) {
        durations = requests.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        request -> metrics.timer(
                                "transfer.requests.duration",
                                "Time from when a request began to wait to its final answer",
                                "request",
                                request.getKey(),
                                "first",
                                String.valueOf(request.getValue()))));
    }

    public void answered(String request, Instant since) {
        Duration waited = Duration.between(since, Instant.now());
        // The app that saved the request can have a clock that is ahead, and a timer drops a negative time.
        Objects.requireNonNull(durations.get(request)).record(waited.isNegative() ? Duration.ZERO : waited);
    }
}
