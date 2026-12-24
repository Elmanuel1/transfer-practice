package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.ledger.models.accountbalance.RememberedBalances;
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
    public List<LedgerAnswer> recordAll(WriterLock lock, RememberedBalances remembered, List<LedgerRequest> requests) {
        Set<ClientId> clientIds = requests.stream().map(LedgerRequest::clientId).collect(Collectors.toSet());
        Set<AccountBalanceId> namedCustomers =
                requests.stream().flatMap(request -> request.customers().stream()).collect(Collectors.toSet());
        Set<OutsideAccount> outsideAccounts =
                requests.stream().flatMap(request -> request.outsideAccount().stream()).collect(Collectors.toSet());
        try {
            Batch saved = lock.commit(tx -> {
                // Before the records. If another writer saves one of these payments in between, a balance is not the same any
                // more, and this save fails.
                remembered.addAll(balances.findAll(remembered.missing(namedCustomers)));
                LedgerRecords savedEarlier = ledger.findByClientIds(clientIds);
                Set<AccountBalanceId> customers = savedEarlier.customersOf(requests);
                remembered.addAll(balances.findAll(remembered.missing(customers)));

                // Works out in memory what each request changes.
                Batch batch = new Batch(savedEarlier, remembered.of(customers), accounts.openAll(tx, outsideAccounts));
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
                return batch;
            });
            remembered.addAll(
                    saved.balanceChanges().stream().map(BalanceChange::after).toList());
            saved.newTransactions().stream()
                    .collect(Collectors.groupingBy(
                            LedgerTransaction::clientId,
                            Collectors.mapping(LedgerTransaction::movement, Collectors.toList())))
                    .forEach((clientId, movements) -> log.info("Recorded {} of {}", movements, clientId));
            saved.newRefusals().forEach(refusal -> log.info("Refused {}, because of {}", refusal.clientId(), refusal.reason()));
            return saved.answers();
        } catch (RuntimeException failed) {
            remembered.clear();
            throw failed;
        }
    }
}
