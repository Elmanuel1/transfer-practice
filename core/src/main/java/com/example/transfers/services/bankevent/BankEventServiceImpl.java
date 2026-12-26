package com.example.transfers.services.bankevent;

import com.example.transfers.database.Database;
import com.example.transfers.models.bankevent.BankEvent;
import com.example.transfers.models.bankevent.RecordedBankEvent;
import com.example.transfers.models.transfer.BankTransfer;
import com.example.transfers.models.transfer.Transfer;
import com.example.transfers.models.transfer.TransferOutcome;
import com.example.transfers.repositories.bankevent.BankEventRepository;
import com.example.transfers.services.transfer.TransferService;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class BankEventServiceImpl implements BankEventService {

    private final BankEventRepository events;
    private final TransferService transfers;
    private final Database database;

    @Override
    public void receive(BankEvent event) {
        database.inTransaction(tx -> {
            // The transfer must exist. The lock comes first: two events for one transfer run one after the other.
            Transfer found = transfers.findForUpdate(tx, event.transferId());
            // This bank must be the one that sends it.
            BankTransfer transfer = found.sentThrough(event.bank());
            Optional<RecordedBankEvent> earlier = events.findByBankAndEventId(event.bank(), event.eventId());
            if (earlier.isPresent()) {
                earlier.get().requireRepeatedBy(event);
                log.atInfo().addKeyValue("transfer_id", transfer.id()).log("Skipped repeated event {} from {}", event.eventId(), event.bank());
                return;
            }
            events.insert(tx, event);
            // The state must allow it: a rejected transfer cannot settle.
            TransferOutcome<?> outcome = transfer.apply(event.type(), event.reasonCode());
            transfers.save(tx, outcome);
            log.atInfo().addKeyValue("transfer_id", transfer.id()).log("Applied {} to transfer {}", event.type(), transfer.id());
        });
    }
}
