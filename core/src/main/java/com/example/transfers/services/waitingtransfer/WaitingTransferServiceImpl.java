package com.example.transfers.services.waitingtransfer;

import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.models.ledger.LedgerResult;
import com.example.ledgerclient.models.ledger.RequestToConfirm;
import com.example.transfers.clients.LedgerRequestMapper;
import com.example.transfers.models.transfer.FirstRequest;
import com.example.transfers.models.transfer.LedgerRequest;
import com.example.transfers.models.transfer.WaitingTransfer;
import com.example.transfers.repositories.waitingtransfer.WaitingTransferRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class WaitingTransferServiceImpl implements WaitingTransferService {

    private final WaitingTransferRepository waitingTransferRepository;
    private final LedgerClient ledgerClient;

    @Override
    public List<WaitingTransfer> findWaiting(Instant since, String afterId, int size) {
        return waitingTransferRepository.findWaiting(since, afterId, size);
    }

    @Override
    public Map<String, LedgerResult> confirm(List<WaitingTransfer> waiting, Instant closeBefore) {
        return ledgerClient.confirm(waiting.stream()
                .map(transfer -> new RequestToConfirm(
                        transfer.id(),
                        LedgerRequestMapper.toRequest(transfer),
                        transfer instanceof FirstRequest && transfer.since().isBefore(closeBefore)))
                .toList());
    }

    @Override
    public int countWaiting(LedgerRequest request, Instant takesMoneyBefore, Instant recordsResultBefore) {
        return waitingTransferRepository.countWaiting(request, takesMoneyBefore, recordsResultBefore);
    }

    @Override
    public Optional<Instant> findOldestWaitingSince(String request) {
        return waitingTransferRepository.findOldestWaitingSince(request);
    }
}
