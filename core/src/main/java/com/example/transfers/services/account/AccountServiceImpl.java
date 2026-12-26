package com.example.transfers.services.account;

import com.example.ledgerclient.clients.LedgerClient;
import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.AccountRow;
import com.example.transfers.repositories.account.AccountRepository;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountServiceImpl implements AccountService {

    private final AccountRepository accounts;
    private final LedgerClient ledger;

    @Override
    public Account find(String id) {
        AccountRow row = accounts.findById(id);
        return new Account(row, ledger.findBalances(id));
    }

    @Override
    public Account findWithPosted(String id) {
        AccountRow row = accounts.findById(id);
        return new Account(row, ledger.findBalancesWithPosted(id));
    }

    @Override
    public List<LedgerEntry> findEntries(String id) {
        // The ledger does not say whether an account exists.
        String known = accounts.findById(id).id();
        List<LedgerEntry> entries = new ArrayList<>();
        List<LedgerEntry> page = ledger.findEntries(known, 0);
        while (!page.isEmpty()) {
            entries.addAll(page);
            page = ledger.findEntries(known, page.getLast().id());
        }
        return entries;
    }
}
