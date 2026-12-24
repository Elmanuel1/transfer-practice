package com.example.ledger.services.accountbalance;

import com.example.ledger.repositories.accountbalance.AccountBalanceRepository;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountBalanceServiceImpl implements AccountBalanceService {

    private final AccountBalanceRepository balances;

    @Override
    public List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids) {
        return balances.findAllForUpdate(tx, ids);
    }

    @Override
    public void saveAll(DbTransaction tx, List<AccountBalance> changed) {
        balances.updateAll(tx, changed);
    }
}
