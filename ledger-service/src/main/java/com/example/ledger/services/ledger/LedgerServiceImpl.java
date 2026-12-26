package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.ledger.models.ledger.Batch;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRecords;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.OutsideAccount;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.account.AccountService;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.models.accountbalance.AccountBalanceId;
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
    private final AccountService accounts;

    @Override
    public List<LedgerAnswer> recordAll(WriterLock lock, List<LedgerRequest> requests) {
        Set<ClientId> clientIds = requests.stream().map(LedgerRequest::clientId).collect(Collectors.toSet());
        Set<AccountBalanceId> namedCustomers =
                requests.stream().flatMap(request -> request.customers().stream()).collect(Collectors.toSet());
        Set<OutsideAccount> outsideAccounts =
                requests.stream().flatMap(request -> request.outsideAccount().stream()).collect(Collectors.toSet());
        try {
            Batch saved = lock.commit(tx -> {
                // In the cache before the records are read, so that a balance which another writer changes in between makes
                // this save fail.
                balances.findAll(namedCustomers);
                LedgerRecords existingRecords = ledger.findByClientIds(clientIds);
                Set<AccountBalanceId> customers = existingRecords.customersOf(requests);

                // Works out in memory what each request changes.
                Batch batch = new Batch(
                        existingRecords,
                        balances.findAll(customers),
                        accounts.findOrOpen(tx, outsideAccounts, existingRecords.outsideAccountsOfNewPayments(requests)));
                for (int i = 0; i < requests.size(); i++) {
                    LedgerRequest request = requests.get(i);
                    try {
                        batch.add(request);
                    } catch (Error failed) {
                        existingRecords.throwIfAnsweredBefore(request, failed);
                        throw new RequestFailedException(request.clientId().toString(), i, failed);
                    }
                }

                balances.saveAll(tx, batch.balanceChanges());
                ledger.insertTransactions(tx, batch.newTransactions());
                ledger.insertRefusals(tx, batch.refusedPayments());

                balances.requireUnchanged(batch.balancesToCheck());
                if (batch.onlyRepeats()) {
                    ledger.insertMark(tx);
                }
                return batch;
            });
            balances.updateCache(
                    saved.balanceChanges().stream().map(BalanceChange::after).toList());
            saved.newTransactions().stream()
                    .collect(Collectors.groupingBy(
                            LedgerTransaction::clientId,
                            Collectors.mapping(LedgerTransaction::movement, Collectors.toList())))
                    .forEach((clientId, movements) -> log.info("Recorded {} of {}", movements, clientId));
            saved.refusedPayments().forEach(refusal -> log.info("Refused {}, because of {}", refusal.clientId(), refusal.reason()));
            return saved.answers();
        } catch (RuntimeException failed) {
            balances.clearCache();
            throw failed;
        }
    }
}
