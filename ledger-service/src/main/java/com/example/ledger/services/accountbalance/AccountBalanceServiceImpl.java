package com.example.ledger.services.accountbalance;

import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.exception.LedgerChangedException.Changed;
import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.ledger.repositories.accountbalance.AccountBalanceRepository;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountBalanceServiceImpl implements AccountBalanceService {

    private final AccountBalanceRepository balances;

    @Override
    public List<AccountBalance> findAll(Set<AccountBalanceId> ids) {
        return balances.findAllByIds(ids);
    }

    @Override
    public void saveAll(DbTransaction tx, List<BalanceChange> changes) {
        if (balances.updateAll(tx, changes) != changes.size()) {
            throw new LedgerChangedException(Changed.BALANCES, changes.size());
        }
    }

    @Override
    public void requireUnchanged(DbTransaction tx, List<AccountBalance> expected) {
        Set<AccountBalanceId> ids = expected.stream().map(AccountBalance::id).collect(Collectors.toSet());
        if (!Set.copyOf(balances.findAllForUpdate(tx, ids)).equals(Set.copyOf(expected))) {
            throw new LedgerChangedException(Changed.BALANCES, expected.size());
        }
    }
}
