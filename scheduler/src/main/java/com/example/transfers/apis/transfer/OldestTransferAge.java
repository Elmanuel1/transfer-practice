package com.example.transfers.apis.transfer;

import com.example.transfers.config.Metrics;
import com.example.transfers.services.transfer.TransferService;
import java.time.Instant;
import org.springframework.stereotype.Component;

/** Reports how late the oldest scheduled transfer is, and how long the oldest payment has been at its bank. No request waits for these. */
@Component
class OldestTransferAge {

    private static final String NAME = "transfers.oldest.age";
    private static final String DESCRIPTION = "Time that the oldest transfer is in this state";

    OldestTransferAge(TransferService transfers, Metrics metrics) {
        metrics.age(NAME, DESCRIPTION, () -> transfers.findOldestDueSince(Instant.now()).orElseGet(Instant::now), "state", "due");
        metrics.age(NAME, DESCRIPTION, () -> transfers.findOldestAtBankSince().orElseGet(Instant::now), "state", "at_bank");
    }
}
