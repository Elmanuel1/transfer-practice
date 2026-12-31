package com.example.transfers.apis.transfer;

import com.example.transfers.config.Metrics;
import com.example.transfers.services.transfer.TransferService;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Reports how late the oldest scheduled transfer is, because no request waits for it. */
@Component
class OldestTransferAge {

    OldestTransferAge(TransferService transferService, Metrics metrics) {
        metrics.age(
                "transfers.oldest.age",
                "Time that the oldest transfer is in this state",
                () -> transferService.findOldestDueSince(Instant.now()).orElseGet(Instant::now),
                "state",
                "due");
    }
}
