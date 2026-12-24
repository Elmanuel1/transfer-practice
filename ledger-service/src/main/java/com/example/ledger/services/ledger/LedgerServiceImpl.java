package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.exception.LedgerChangedException.Changed;
import com.example.ledger.models.ledger.Batch;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRecords;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.models.accountbalance.AccountBalance;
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
    public List<LedgerAnswer> recordAll(WriterLock lock, List<LedgerRequest> requests) {
        Set<String> transferIds = requests.stream().map(LedgerRequest::transferId).collect(Collectors.toSet());
        Batch saved = lock.commit(tx -> {
            LedgerRecords savedEarlier = ledger.findByTransferIds(transferIds);
            Set<AccountBalanceId> customers = new HashSet<>(savedEarlier.customers());
            requests.forEach(request -> customers.addAll(request.customers()));
            List<AccountBalance> customerBalances = balances.findAll(customers);

            // Works out in memory what each request changes.
            Batch batch = new Batch(savedEarlier, customerBalances);
            for (LedgerRequest request : requests) {
                batch.add(request);
            }

            balances.saveAll(tx, batch.balanceChanges());
            ledger.insertTransactions(tx, batch.newTransactions());
            ledger.insertRefusals(tx, batch.newRefusals());

            balances.requireUnchanged(tx, batch.balancesWithTooLittle());
            if (batch.onlyRepeats()) {
                ledger.insertMark(tx);
            }
            // Last, because the balances are locked now. Another writer has saved its answer by now, or waits for ours.
            if (!ledger.findByTransferIds(transferIds).equals(batch.allRecords())) {
                throw new LedgerChangedException(Changed.TRANSFERS, transferIds.size());
            }
            return batch;
        });
        saved.newTransactions().stream()
                .collect(Collectors.groupingBy(
                        LedgerTransaction::transferId, Collectors.mapping(LedgerTransaction::id, Collectors.toList())))
                .forEach((transferId, ids) -> log.info("Recorded {}", ids));
        saved.newRefusals().forEach(refusal ->
                log.info("Refused {}, because of {}", refusal.transaction().id(), refusal.reason()));
        return saved.answers();
    }
}
