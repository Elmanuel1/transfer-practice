package com.example.ledger.services.accountbalance;

import com.example.ledger.config.WriterSizes;
import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.models.accountbalance.BalanceChange;
import com.example.ledger.models.accountbalance.CachedBalances;
import com.example.ledger.repositories.accountbalance.AccountBalanceRepository;
import com.example.transfers.database.DbTransaction;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;

@Service
class AccountBalanceServiceImpl implements AccountBalanceService {

    private final AccountBalanceRepository balances;
    private final CachedBalances cached;

    AccountBalanceServiceImpl(AccountBalanceRepository balances, WriterSizes sizes) {
        this.balances = balances;
        cached = new CachedBalances(sizes.cachedBalances());
    }

    @Override
    public List<AccountBalance> findAll(Set<AccountBalanceId> ids) {
        cached.addAll(balances.findAllByIds(cached.missing(ids)));
        return cached.of(ids);
    }

    @Override
    public void saveAll(DbTransaction tx, List<BalanceChange> changes) {
        if (balances.updateAll(tx, changes) != changes.size()) {
            throw new LedgerChangedException(changes.size());
        }
    }

    @Override
    public void requireUnchanged(DbTransaction tx, List<AccountBalance> expected) {
        Set<AccountBalanceId> ids = expected.stream().map(AccountBalance::id).collect(Collectors.toSet());
        if (!Set.copyOf(balances.findAllForUpdate(tx, ids)).equals(Set.copyOf(expected))) {
            throw new LedgerChangedException(expected.size());
        }
    }

    @Override
    public void updateCache(List<AccountBalance> committed) {
        cached.addAll(committed);
    }

    @Override
    public void clearCache() {
        cached.clear();
    }
}
