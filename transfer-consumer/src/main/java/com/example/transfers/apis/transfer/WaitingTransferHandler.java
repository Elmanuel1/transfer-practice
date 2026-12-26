package com.example.transfers.apis.transfer;

import com.example.transfers.config.ConsumerProperties;
import com.example.transfers.config.Metrics;
import com.example.transfers.config.RequestHandler;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.services.transfer.TransferService;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Carries out what a transfer waits for. Several instances can get the same message: the ledger does each request once, and gives a repeat the same answer. */
@Component
class WaitingTransferHandler implements RequestHandler {

    private final TransferService transfers;
    private final ConsumerProperties properties;
    private final Map<LedgerRequest, Timer> durations = new EnumMap<>(LedgerRequest.class);

    WaitingTransferHandler(TransferService transfers, ConsumerProperties properties, Metrics metrics) {
        this.transfers = transfers;
        this.properties = properties;
        for (LedgerRequest request : LedgerRequest.values()) {
            durations.put(
                    request,
                    metrics.timer(
                            "transfer.requests.duration",
                            "Time from when a request began to wait to its final answer",
                            "request",
                            request.name(),
                            "first",
                            String.valueOf(request.isFirst())));
        }
    }

    @Override
    public String topic() {
        return properties.topic();
    }

    @Override
    public Set<String> requests() {
        return Arrays.stream(LedgerRequest.values()).map(LedgerRequest::name).collect(Collectors.toSet());
    }

    @Override
    public List<Duration> delays() {
        return properties.retryDelays();
    }

    @Override
    public void handle(String transferId) {
        transfers.carryOut(transferId, properties.firstRequestMinAge(), Instant.now()).ifPresent(answered -> {
            Duration waited = Duration.between(answered.since(), Instant.now());
            // The app that saved the request can have a clock that is ahead, and a timer drops a negative time.
            Objects.requireNonNull(durations.get(answered.request())).record(waited.isNegative() ? Duration.ZERO : waited);
        });
    }
}
