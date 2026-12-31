package com.example.transfers.apis.transfer;

import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.transfers.config.ConfirmHandler;
import com.example.transfers.config.Metrics;
import com.example.transfers.config.RequestTimer;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.services.transfer.TransferService;
import com.example.transfers.services.waitingtransfer.WaitingTransferService;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Asks the ledger what it has for the transfers that wait for long. One that cannot be saved does not stop the others. */
@Slf4j
@Component
class WaitingTransferConfirm implements ConfirmHandler {

    private final WaitingTransferService waitingTransferService;
    private final TransferService transferService;
    private final RequestTimer timer;

    WaitingTransferConfirm(WaitingTransferService waitingTransferService, TransferService transferService, Metrics metrics) {
        this.waitingTransferService = waitingTransferService;
        this.transferService = transferService;
        this.timer = new RequestTimer(
                metrics, Arrays.stream(LedgerRequest.values()).collect(Collectors.toMap(LedgerRequest::name, LedgerRequest::isFirst)));
    }

    @Override
    public Set<String> requests() {
        return Arrays.stream(LedgerRequest.values()).map(LedgerRequest::name).collect(Collectors.toSet());
    }

    @Override
    public int countOverdue(String request, Instant takesMoneyBefore, Instant recordsResultBefore) {
        return waitingTransferService.countWaiting(LedgerRequest.valueOf(request), takesMoneyBefore, recordsResultBefore);
    }

    @Override
    public void confirm(Instant waitingSince, Instant closeBefore, int size) {
        List<WaitingTransfer> page = waitingTransferService.findWaiting(waitingSince, "", size);
        while (!page.isEmpty()) {
            Map<String, LedgerResult> results = waitingTransferService.confirm(page, closeBefore);
            for (WaitingTransfer asked : page) {
                try {
                    transferService
                            .saveResult(asked, Objects.requireNonNull(results.get(asked.id())), closeBefore, Instant.now())
                            .ifPresent(saved -> timer.answered(asked.request().name(), asked.since()));
                } catch (RuntimeException exception) {
                    log.atError().addKeyValue("transfer_id", asked.id()).setCause(exception).log(
                            "The answer for transfer {} was not saved, the next run asks again", asked.id());
                }
            }
            page = waitingTransferService.findWaiting(waitingSince, page.getLast().id(), size);
        }
    }
}
