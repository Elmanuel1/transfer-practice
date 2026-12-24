package com.example.transfers.services.accountbalance;

import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.repositories.accountbalance.AccountBalanceRepository;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountBalanceServiceImpl implements AccountBalanceService {

    private final AccountBalanceRepository balances;

    @Override
    public List<AccountBalance> findAll(String accountId) {
        return balances.findByAccountId(accountId);
    }

    @Override
    public List<AccountBalance> findAllForUpdate(DbTransaction tx, List<AccountBalanceId> ids) {
        return ids.stream()
                .sorted(Comparator.comparing(AccountBalanceId::accountId).thenComparing(AccountBalanceId::currency))
                .map(id -> balances.findByIdForUpdate(tx, id))
                .toList();
    }

    @Override
    public void save(DbTransaction tx, AccountBalance balance) {
        balances.update(tx, balance);
    }
}
