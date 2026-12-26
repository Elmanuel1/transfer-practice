package com.example.transfers.apis.transfer;

import com.example.transfers.config.ConsumerProperties;
import com.example.transfers.config.Metrics;
import com.example.transfers.config.RequestHandler;
import com.example.transfers.models.transfer.FirstRequest;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.services.transfer.TransferService;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Carries out what a transfer waits for. Several instances can get the same message: the row lock lets only one of them do it. */
@Component
@RequiredArgsConstructor
class WaitingTransferHandler implements RequestHandler {

    private final TransferService transfers;
    private final ConsumerProperties properties;
    private final Metrics metrics;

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
        transfers
                .carryOut(transferId, properties.firstRequestMinAge(), Instant.now())
                .ifPresent(answered -> metrics.timer(
                                "transfer.requests.duration",
                                "Time from when a request began to wait to its final answer",
                                "request",
                                answered.request().name(),
                                "first",
                                String.valueOf(answered instanceof FirstRequest))
                        .record(Duration.between(answered.since(), Instant.now())));
    }
}
