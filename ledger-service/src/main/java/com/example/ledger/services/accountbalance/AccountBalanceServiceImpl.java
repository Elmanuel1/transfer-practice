package com.example.ledger.services.accountbalance;

import com.example.ledger.exception.UnknownAccountException;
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
    public List<AccountBalance> findAllForUpdate(DbTransaction tx, Set<AccountBalanceId> ids) {
        List<AccountBalance> locked = balances.findAllForUpdate(tx, ids);
        Set<AccountBalanceId> stored = locked.stream().map(AccountBalance::id).collect(Collectors.toSet());
        Set<String> unknown = ids.stream()
                .filter(id -> !stored.contains(id))
                .map(AccountBalanceId::accountId)
                .collect(Collectors.toSet());
        if (!unknown.isEmpty()) {
            unknown.removeAll(balances.findOurOwnAccountIds(Set.copyOf(unknown)));
        }
        if (!unknown.isEmpty()) {
            throw new UnknownAccountException(unknown);
        }
        return locked;
    }

    @Override
    public void saveAll(DbTransaction tx, List<AccountBalance> changed) {
        balances.updateAll(tx, changed);
    }
}
