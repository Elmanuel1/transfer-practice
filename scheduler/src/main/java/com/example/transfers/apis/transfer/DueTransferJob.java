package com.example.transfers.apis.transfer;

import com.example.transfers.services.transfer.TransferService;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs in every copy of the scheduler. The row lock lets only one of them send a transfer. One that fails does not stop the others. */
@Slf4j
@Component
@RequiredArgsConstructor
class DueTransferJob {

    private final TransferService transferService;

    @Scheduled(fixedDelayString = "${transfers.send-due-every}")
    void sendDue() {
        for (String id : transferService.findDue(Instant.now())) {
            try {
                // The time of this transfer, not of the run: the rate can get too old while the others are sent.
                transferService.sendScheduled(id, Instant.now());
            } catch (RuntimeException exception) {
                log.atError()
                        .addKeyValue("transfer_id", id)
                        .setCause(exception)
                        .log("Scheduled transfer {} was not sent, the next run tries it again", id);
            }
        }
    }
}
