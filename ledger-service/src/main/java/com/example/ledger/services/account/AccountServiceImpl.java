package com.example.ledger.services.account;

import com.example.ledger.exception.UnknownAccountException;
import com.example.ledger.repositories.account.AccountRepository;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountServiceImpl implements AccountService {

    private final AccountRepository accounts;

    @Override
    public void requireOurOwn(Set<AccountBalanceId> ids) {
        if (ids.isEmpty()) {
            return;
        }
        Set<AccountBalanceId> unknown = new HashSet<>(ids);
        unknown.removeAll(accounts.findOurOwn(ids));
        if (!unknown.isEmpty()) {
            throw new UnknownAccountException(unknown);
        }
    }
}
