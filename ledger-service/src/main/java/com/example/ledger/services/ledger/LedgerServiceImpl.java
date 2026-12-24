package com.example.ledger.services.ledger;

import com.example.ledger.exception.TransferChangedException;
import com.example.ledger.exception.UnknownAccountException;
import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.ledger.models.ledger.LedgerTransactions;
import com.example.ledger.models.ledger.Bookkeeping;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.database.Database;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final Database database;
    private final LedgerRepository ledger;
    private final AccountBalanceService balances;

    @Override
    public LedgerAnswer record(LedgerRequest request) {
        String transferId = request.transferId();
        // A post names no customer. The hold that it finishes does, and never changes, so it is read before the locks.
        Set<AccountBalanceId> customers = customersOf(request, ledger.findAllByTransferId(transferId));
        return database.inTransaction(tx -> {
            List<AccountBalance> before = balances.findAllForUpdate(tx, customers);
            // Requests of one transfer lock the same sender, so nothing else is recorded for it after this look.
            List<LedgerTransaction> recorded = ledger.findAllByTransferId(transferId);
            LedgerTransactions transactions = Bookkeeping.transactionsOf(request, recorded);
            if (transactions.areAmong(recorded)) {
                return new LedgerAnswer.Recorded();
            }
            Bookkeeping.requireInOrder(request, recorded);
            if (!customers.containsAll(customersOf(request, recorded))) {
                throw new TransferChangedException(transferId);
            }
            Optional<RefusalReason> refusal = ledger.findRefusalByTransferId(transferId);
            if (refusal.isPresent()) {
                return new LedgerAnswer.Refused(refusal.get());
            }
            Set<AccountBalanceId> unknown = new HashSet<>(customers);
            before.forEach(balance -> unknown.remove(balance.id()));
            if (!unknown.isEmpty()) {
                throw new UnknownAccountException(unknown);
            }
            List<AccountBalance> after =
                    before.stream().map(transactions::applyTo).toList();
            if (after.stream().anyMatch(AccountBalance::isOverdrawn)) {
                ledger.insertRefusal(tx, transactions, RefusalReason.INSUFFICIENT_FUNDS);
                log.info("Refused {}, there is too little money", transactions.ids());
                return new LedgerAnswer.Refused(RefusalReason.INSUFFICIENT_FUNDS);
            }
            balances.saveAll(tx, after);
            ledger.insertAll(tx, transactions);
            log.info("Recorded {}", transactions.ids());
            return new LedgerAnswer.Recorded();
        });
    }

    private static Set<AccountBalanceId> customersOf(LedgerRequest request, List<LedgerTransaction> recorded) {
        Set<AccountBalanceId> customers = new HashSet<>(request.customers());
        recorded.forEach(transaction -> customers.addAll(transaction.customers()));
        return customers;
    }
}
