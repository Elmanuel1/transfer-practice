package com.example.transfers.services.ledger;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.PostedEntry;
import com.example.transfers.repositories.ledger.LedgerRepository;
import com.example.transfers.services.account.AccountService;
import com.example.transfers.services.accountbalance.AccountBalanceService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final LedgerRepository ledger;
    private final AccountService accounts;
    private final AccountBalanceService balances;

    @Override
    public void record(DbTransaction tx, List<AccountBalance> locked, List<LedgerTransaction> transactions) {
        if (transactions.isEmpty()) {
            return;
        }
        for (AccountBalance balance : locked) {
            AccountBalance after = balance.afterAll(transactions);
            if (after.isOverdrawn()) {
                throw new InsufficientFundsException(after.id().accountId(), after.currency().name());
            }
            balances.save(tx, after);
        }
        ledger.insertAll(tx, transactions);
    }

    @Override
    public List<PostedEntry> findPosted(String accountId) {
        Account account = accounts.find(accountId);
        return ledger.findPostedByAccountIdNewestFirst(account.id());
    }
}
