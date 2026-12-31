package com.example.transfers.apis.transfer;

import com.example.transfers.config.Metrics;
import com.example.transfers.models.transfer.BankRequest;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.services.waitingtransfer.WaitingTransferService;
import java.time.Instant;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/** Reports how long the oldest request waits, read from the database each time. So it is there when the consumer is down. */
@Component
class WaitingTransferAge {

    WaitingTransferAge(WaitingTransferService waitingTransferService, Metrics metrics) {
        Stream.<Enum<?>>concat(Stream.of(LedgerRequest.values()), Stream.of(BankRequest.values())).forEach(request -> metrics.age(
                    "transfer.requests.oldest.age",
                    "Time that the oldest request waits for its answer",
                    () -> waitingTransferService.findOldestWaitingSince(request.name()).orElseGet(Instant::now),
                    "request",
                    request.name()));
    }
}
