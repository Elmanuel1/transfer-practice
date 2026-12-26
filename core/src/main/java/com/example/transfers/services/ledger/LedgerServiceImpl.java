package com.example.transfers.services.ledger;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.ledger.LedgerAnswer;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.PostedEntry;
import com.example.transfers.repositories.ledger.LedgerRepository;
import com.example.transfers.services.account.AccountService;
import com.example.transfers.services.accountbalance.AccountBalanceService;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final LedgerRepository ledger;
    private final AccountService accounts;
    private final AccountBalanceService balances;

    @Override
    public LedgerAnswer record(DbTransaction tx, List<AccountBalance> locked, List<LedgerTransaction> transactions) {
        if (transactions.isEmpty()) {
            return new LedgerAnswer.Recorded();
        }
        List<AccountBalance> newBalances =
                locked.stream().map(balance -> balance.afterAll(transactions)).toList();
        Optional<AccountBalance> overdrawn =
                newBalances.stream().filter(AccountBalance::isOverdrawn).findFirst();
        if (overdrawn.isPresent()) {
            return new LedgerAnswer.InsufficientFunds(overdrawn.get().id());
        }
        newBalances.forEach(balance -> balances.save(tx, balance));
        ledger.insertAll(tx, transactions);
        return new LedgerAnswer.Recorded();
    }

    @Override
    public List<PostedEntry> findPosted(String accountId) {
        Account account = accounts.find(accountId);
        return ledger.findPostedByAccountIdNewestFirst(account.id());
    }
}
