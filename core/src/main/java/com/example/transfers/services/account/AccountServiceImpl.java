package com.example.transfers.services.account;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.account.Account;
import com.example.transfers.models.account.Balance;
import com.example.transfers.models.account.BalanceId;
import com.example.transfers.repositories.account.AccountRepository;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountServiceImpl implements AccountService {

    private final AccountRepository accounts;

    @Override
    public Account find(String id) {
        return accounts.findById(id);
    }

    @Override
    public List<Balance> findBalancesForUpdate(DbTransaction tx, List<BalanceId> ids) {
        return ids.stream()
                .sorted(Comparator.comparing(BalanceId::accountId).thenComparing(BalanceId::currency))
                .map(id -> accounts.findBalanceForUpdate(tx, id))
                .toList();
    }

    @Override
    public void save(DbTransaction tx, Balance balance) {
        accounts.updateBalance(tx, balance);
    }
}
