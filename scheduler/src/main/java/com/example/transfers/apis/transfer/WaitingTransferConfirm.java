package com.example.transfers.apis.transfer;

import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.transfers.config.ConfirmHandler;
import com.example.transfers.config.Metrics;
import com.example.transfers.config.RequestDurations;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.services.transfer.TransferService;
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

    private final TransferService transfers;
    private final RequestDurations durations;

    WaitingTransferConfirm(TransferService transfers, Metrics metrics) {
        this.transfers = transfers;
        this.durations = new RequestDurations(
                metrics, Arrays.stream(LedgerRequest.values()).collect(Collectors.toMap(LedgerRequest::name, LedgerRequest::isFirst)));
    }

    @Override
    public Set<String> requests() {
        return Arrays.stream(LedgerRequest.values()).map(LedgerRequest::name).collect(Collectors.toSet());
    }

    @Override
    public int countOverdue(String request, Instant takesMoneyBefore, Instant recordsResultBefore) {
        return transfers.countWaiting(LedgerRequest.valueOf(request), takesMoneyBefore, recordsResultBefore);
    }

    @Override
    public void confirm(Instant waitingSince, Instant closeBefore, int size) {
        List<WaitingTransfer> page = transfers.findWaiting(waitingSince, "", size);
        while (!page.isEmpty()) {
            Map<String, LedgerAnswer> answers = transfers.confirm(page, closeBefore);
            for (WaitingTransfer asked : page) {
                try {
                    transfers
                            .saveAnswer(asked, Objects.requireNonNull(answers.get(asked.id())), closeBefore, Instant.now())
                            .ifPresent(saved -> durations.answered(asked.request().name(), asked.since()));
                } catch (RuntimeException exception) {
                    log.atError().addKeyValue("transfer_id", asked.id()).setCause(exception).log(
                            "The answer for transfer {} was not saved, the next run asks again", asked.id());
                }
            }
            page = transfers.findWaiting(waitingSince, page.getLast().id(), size);
        }
    }
}
