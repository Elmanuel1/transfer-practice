package com.example.transfers.apis.transfer;

import com.example.transfers.config.ConsumerProperties;
import com.example.transfers.config.Metrics;
import com.example.transfers.config.RequestDurations;
import com.example.transfers.config.RequestHandler;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.services.transfer.TransferService;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Carries out what a transfer waits for. Several instances can get the same message: the ledger does each request once, and gives a repeat the same answer. */
@Component
class WaitingTransferHandler implements RequestHandler {

    private final TransferService transfers;
    private final ConsumerProperties properties;
    private final RequestDurations durations;

    WaitingTransferHandler(TransferService transfers, ConsumerProperties properties, Metrics metrics) {
        this.transfers = transfers;
        this.properties = properties;
        this.durations = new RequestDurations(
                metrics, Arrays.stream(LedgerRequest.values()).collect(Collectors.toMap(LedgerRequest::name, LedgerRequest::isFirst)));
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
        transfers
                .carryOut(transferId, properties.firstRequestMinAge(), properties.firstRequestMaxAge(), Instant.now())
                .ifPresent(answered -> durations.answered(answered.request().name(), answered.since()));
    }
}
