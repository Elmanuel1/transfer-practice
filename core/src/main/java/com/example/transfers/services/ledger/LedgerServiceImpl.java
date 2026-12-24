package com.example.transfers.services.ledger;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.PostedEntry;
import com.example.transfers.repositories.ledger.LedgerRepository;
import com.example.transfers.services.account.AccountService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class LedgerServiceImpl implements LedgerService {

    private final LedgerRepository ledger;
    private final AccountService accounts;

    @Override
    public void record(DbTransaction tx, List<Balance> locked, List<LedgerTransaction> transactions) {
        if (transactions.isEmpty()) {
            return;
        }
        for (Balance balance : locked) {
            accounts.save(tx, balance.afterAll(transactions));
        }
        ledger.insertAll(tx, transactions);
    }

    @Override
    public List<PostedEntry> findPosted(String accountId) {
        Account account = accounts.find(accountId);
        return ledger.findPostedByAccountIdNewestFirst(account.id());
    }
}
