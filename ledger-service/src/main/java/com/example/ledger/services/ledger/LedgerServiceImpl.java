package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.exception.LedgerChangedException.Changed;
import com.example.ledger.models.ledger.LedgerRecords;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.Prepared;
import com.example.ledger.models.ledger.RequestGroup;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.database.Committed;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final LedgerRepository ledger;
    private final AccountBalanceService balances;

    @Override
    public Committed<Prepared> recordAll(WriterLock lock, List<LedgerRequest> requests) {
        Set<String> transferIds = requests.stream().map(LedgerRequest::transferId).collect(Collectors.toSet());
        Committed<Prepared> saved = lock.commit(tx -> {
            LedgerRecords before = ledger.findRecords(transferIds);
            Set<AccountBalanceId> customers = new HashSet<>(before.customers());
            requests.forEach(request -> customers.addAll(request.customers()));
            RequestGroup group = new RequestGroup(before, balances.findAll(customers));
            requests.forEach(group::add);
            Prepared prepared = group.prepared();

            balances.saveAll(tx, prepared.changes());
            ledger.insertAll(tx, prepared.transactions());
            ledger.insertRefusals(tx, prepared.refusals());
            balances.requireUnchanged(tx, prepared.refusedBalances());
            if (prepared.onlyRepeats()) {
                ledger.insertMark(tx);
            }
            // Last, because the balances are locked now. Another writer has saved its answer by now, or waits for ours.
            if (!ledger.findRecords(transferIds).equals(prepared.after())) {
                throw new LedgerChangedException(Changed.TRANSFERS, transferIds.size());
            }
            return prepared;
        });
        saved.value().transactions().stream()
                .collect(Collectors.groupingBy(
                        LedgerTransaction::transferId, Collectors.mapping(LedgerTransaction::id, Collectors.toList())))
                .forEach((transferId, ids) -> log.info("Recorded {}", ids));
        saved.value().refusals().forEach(refusal ->
                log.info("Refused {}, because of {}", refusal.transaction().id(), refusal.reason()));
        return saved;
    }
}
