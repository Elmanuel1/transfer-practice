package com.example.transfers.apis.transfer;

import com.example.transfers.config.BankPaymentProperties;
import com.example.transfers.config.ConsumerProperties;
import com.example.transfers.config.Metrics;
import com.example.transfers.config.RequestHandler;
import com.example.transfers.config.RequestTimer;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.services.bankpayment.BankPaymentService;
import com.example.transfers.services.transfer.TransferService;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Asks the ledger or a bank for what a transfer waits for. Several instances can get the same message: each request is done once, and a repeat gets the same answer. */
@Component
class WaitingTransferHandler implements RequestHandler {

    private final TransferService transferService;
    private final BankPaymentService bankPaymentService;
    private final BankPaymentProperties limits;
    private final ConsumerProperties properties;
    private final RequestTimer timer;

    WaitingTransferHandler(
            TransferService transferService, BankPaymentService bankPaymentService, ConsumerProperties properties, BankPaymentProperties limits, Metrics metrics) {
        this.transferService = transferService;
        this.bankPaymentService = bankPaymentService;
        this.limits = limits;
        this.properties = properties;
        this.timer = new RequestTimer(
                metrics, Arrays.stream(LedgerRequest.values()).collect(Collectors.toMap(LedgerRequest::name, LedgerRequest::isFirst)));
    }

    @Override
    public String topic() {
        return properties.topic();
    }

    @Override
    public Set<String> requests() {
        return Stream.concat(Arrays.stream(LedgerRequest.values()), Arrays.stream(BankRequest.values())).map(Enum::name).collect(Collectors.toSet());
    }

    @Override
    public List<Duration> delays() {
        return properties.retryDelays();
    }

    @Override
    public void handle(String transferId, String request) {
        Instant now = Instant.now();
        // An old message finds nothing to do: the transfer sent a newer one when it began to wait for something else.
        if (BankRequest.has(request)) {
            bankPaymentService.carryOut(transferId, now.minus(limits.sendLimit()), now);
            return;
        }
        transferService
                .carryOut(transferId, properties.firstRequestMinAge(), properties.firstRequestMaxAge(), now)
                .ifPresent(answered -> timer.answered(answered.request().name(), answered.since()));
    }
}
