package com.example.ledger.services.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.models.ledger.RefusalReason;
import com.example.ledger.models.ledger.LedgerRequest;
import com.example.ledger.models.ledger.LedgerRules;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.account.AccountService;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.database.Database;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.LedgerTransaction;
import java.util.List;
import java.util.Optional;
import java.util.Set;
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
    private final AccountService accounts;

    @Override
    public LedgerAnswer record(LedgerRequest request) {
        // Read before the transaction, so no lock waits for it. Our own accounts do not change during a payment.
        Set<AccountBalanceId> ourOwn = accounts.findOurOwn(request.accounts());
        try {
            return database.inTransaction(tx -> {
                List<AccountBalance> customers = balances.findAllForUpdate(tx, request.accounts());
                Optional<LedgerAnswer> first = findAnswer(request);
                if (first.isPresent()) {
                    return first.get();
                }
                LedgerRules.requireKnownAccounts(request, customers, ourOwn);
                LedgerRules.requireOnlyItsOwnHolds(request, customers, ledger.findAllByIds(request.parentIds()));
                List<AccountBalance> newBalances = request.newBalances(customers);
                LedgerRules.requireHoldCanEnd(request, newBalances);
                if (newBalances.stream().anyMatch(AccountBalance::isOverdrawn)) {
                    ledger.insertRefusal(tx, request, RefusalReason.INSUFFICIENT_FUNDS);
                    log.info("Refused {}, there is too little money", request.transactionIds());
                    return new LedgerAnswer.Refused(RefusalReason.INSUFFICIENT_FUNDS);
                }
                balances.saveAll(tx, newBalances);
                ledger.insertAll(tx, request.transactions());
                log.info("Recorded {}", request.transactionIds());
                return new LedgerAnswer.Recorded();
            });
        } catch (DataIntegrityViolationException refused) {
            // A request without a customer's balance locks nothing, so the same request can be recorded between the look and
            // the insert. Then the first answer counts.
            Optional<LedgerAnswer> first = findAnswer(request);
            if (first.isPresent()) {
                return first.get();
            }
            throw new InvalidLedgerRequestException(request.transferId(), refused);
        }
    }

    private Optional<LedgerAnswer> findAnswer(LedgerRequest request) {
        Optional<RefusalReason> refusal = ledger.findRefusalByIds(request.transactionIds());
        if (refusal.isPresent()) {
            return refusal.map(LedgerAnswer.Refused::new);
        }
        List<LedgerTransaction> recorded = ledger.findAllByIds(request.transactionIds());
        if (recorded.isEmpty()) {
            return Optional.empty();
        }
        if (!request.isSameAs(recorded)) {
            throw new DifferentAmountsException(request.transferId());
        }
        return Optional.of(new LedgerAnswer.Recorded());
    }
}
