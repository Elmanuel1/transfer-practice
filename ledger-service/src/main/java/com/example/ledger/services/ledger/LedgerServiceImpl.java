package com.example.ledger.services.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.ledger.models.ledger.Batch;
import com.example.ledger.models.ledger.ClientId;
import com.example.ledger.models.ledger.LedgerCommand;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerResult;
import com.example.ledger.models.ledger.OutsideAccount;
import com.example.ledger.models.ledger.PaymentHistory;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.account.AccountService;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.database.StandbyWait;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final LedgerRepository ledger;
    private final AccountBalanceService balances;
    private final AccountService accounts;
    private final StandbyWait standby;

    @Override
    public List<LedgerResult> processAll(WriterLock lock, List<LedgerCommand> commands) {
        // Only these can need a balance or a new account.
        List<LedgerRequest> toRecord = commands.stream()
                .filter(LedgerCommand.Record.class::isInstance)
                .map(LedgerCommand::request)
                .toList();
        Set<ClientId> clientIds =
                commands.stream().map(command -> command.request().clientId()).collect(Collectors.toSet());
        Set<AccountBalanceId> namedCustomers =
                toRecord.stream().flatMap(request -> request.customers().stream()).collect(Collectors.toSet());
        Set<OutsideAccount> outsideAccounts =
                commands.stream().flatMap(command -> command.request().outsideAccount().stream()).collect(Collectors.toSet());
        try {
            Batch saved = lock.commit(tx -> {
                // In the cache before the records are read, so that a balance which another writer changes in between makes
                // this save fail.
                balances.findAll(namedCustomers);
                PaymentHistory paymentHistory = ledger.findByClientIds(clientIds);
                Set<AccountBalanceId> customers = paymentHistory.customersOf(toRecord);

                // Works out in memory what each request changes.
                Batch batch = new Batch(
                        paymentHistory,
                        balances.findAll(customers),
                        accounts.findOrOpen(tx, outsideAccounts, paymentHistory.outsideAccountsOfNewPayments(toRecord)));
                for (int i = 0; i < commands.size(); i++) {
                    LedgerCommand command = commands.get(i);
                    try {
                        command.addTo(batch);
                    } catch (Error failed) {
                        paymentHistory.throwIfProcessedBefore(command, failed);
                        throw new RequestFailedException(command.request().clientId().toString(), i, failed);
                    }
                }

                balances.saveAll(tx, batch.balanceChanges());
                ledger.insertTransactions(tx, batch.newTransactions());
                ledger.insertRefusals(tx, batch.refusedPayments());

                balances.requireUnchanged(batch.balancesToCheck());
                if (batch.onlyRepeats()) {
                    standby.waitAtCommit(tx);
                }
                return batch;
            });
            balances.updateCache(
                    saved.balanceChanges().stream().map(BalanceChange::after).toList());
            return saved.results();
        } catch (RuntimeException failed) {
            balances.clearCache();
            throw failed;
        }
    }
}
