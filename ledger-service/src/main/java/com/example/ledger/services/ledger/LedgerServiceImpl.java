package com.example.ledger.services.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.ledger.exception.InvalidLedgerRequestException;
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
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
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
        // What is recorded never changes, so the hold that a post finishes can be read before the locks.
        LedgerTransactions transactions =
                Bookkeeping.transactionsOf(request, ledger.findAllByTransferId(transferId));
        try {
            return database.inTransaction(tx -> {
                List<AccountBalance> before = balances.findAllForUpdate(tx, transactions.customers());
                Optional<LedgerAnswer> first = findAnswer(transferId, transactions);
                if (first.isPresent()) {
                    return first.get();
                }
                transactions.requireKnown(before);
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
        } catch (DataIntegrityViolationException refused) {
            // A request without a customer's balance locks nothing, so the same request can be recorded between the look and
            // the insert. Then the first answer counts.
            Optional<LedgerAnswer> first = findAnswer(transferId, transactions);
            if (first.isPresent()) {
                return first.get();
            }
            throw new InvalidLedgerRequestException(transferId, refused);
        }
    }

    private Optional<LedgerAnswer> findAnswer(String transferId, LedgerTransactions transactions) {
        List<String> ids = transactions.ids();
        Optional<RefusalReason> refusal = ledger.findRefusalByIds(ids);
        if (refusal.isPresent()) {
            return refusal.map(LedgerAnswer.Refused::new);
        }
        List<LedgerTransaction> recorded = ledger.findAllByTransferId(transferId).stream()
                .filter(transaction -> ids.contains(transaction.id()))
                .toList();
        if (recorded.isEmpty()) {
            return Optional.empty();
        }
        if (!transactions.isSameAs(recorded)) {
            throw new DifferentAmountsException(transferId);
        }
        return Optional.of(new LedgerAnswer.Recorded());
    }
}
