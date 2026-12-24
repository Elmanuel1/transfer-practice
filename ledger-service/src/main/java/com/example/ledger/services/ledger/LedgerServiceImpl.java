package com.example.ledger.services.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.ledger.exception.InvalidStepException;
import com.example.ledger.models.step.MoneyCheck;
import com.example.ledger.models.step.RefusalReason;
import com.example.ledger.models.step.Step;
import com.example.ledger.models.step.StepAnswer;
import com.example.ledger.repositories.ledger.LedgerRepository;
import com.example.ledger.services.account.AccountService;
import com.example.ledger.services.accountbalance.AccountBalanceService;
import com.example.transfers.database.Database;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.ledger.LedgerTransaction;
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
    private final AccountService accounts;

    @Override
    public StepAnswer record(Step step) {
        try {
            return database.inTransaction(tx -> {
                List<AccountBalance> locked = balances.findAllForUpdate(tx, step.balanceIds());
                accounts.requireOurOwn(step.accountsWithout(locked));
                Optional<StepAnswer> first = findAnswer(step);
                if (first.isPresent()) {
                    return first.get();
                }
                step.checkAgainst(ledger.findAllByIds(step.resolvedIds()));
                return switch (step.checkMoney(locked)) {
                    case MoneyCheck.Enough(List<AccountBalance> newBalances) -> {
                        balances.saveAll(tx, newBalances);
                        ledger.insertAll(tx, step.transactions());
                        log.info("Recorded {}", step.transactionIds());
                        yield new StepAnswer.Recorded();
                    }
                    case MoneyCheck.NotEnough() -> {
                        ledger.insertRefusal(tx, step, RefusalReason.INSUFFICIENT_FUNDS);
                        log.info("Refused {}, there is too little money", step.transactionIds());
                        yield new StepAnswer.Refused(RefusalReason.INSUFFICIENT_FUNDS);
                    }
                };
            });
        } catch (DataIntegrityViolationException refused) {
            // A step without a customer's balance locks nothing, so the same step can be recorded between the look and
            // the insert. Then the first answer counts.
            Optional<StepAnswer> first = findAnswer(step);
            if (first.isPresent()) {
                return first.get();
            }
            throw new InvalidStepException(step.transferId(), refused);
        }
    }

    private Optional<StepAnswer> findAnswer(Step step) {
        Optional<RefusalReason> refusal = ledger.findRefusalByIds(step.transactionIds());
        if (refusal.isPresent()) {
            return refusal.map(StepAnswer.Refused::new);
        }
        List<LedgerTransaction> recorded = ledger.findAllByIds(step.transactionIds());
        if (recorded.isEmpty()) {
            return Optional.empty();
        }
        if (!step.isSameAs(recorded)) {
            throw new DifferentAmountsException(step.transferId());
        }
        return Optional.of(new StepAnswer.Recorded());
    }
}
