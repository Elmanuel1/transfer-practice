package com.example.ledger.services.account;

import com.example.ledger.repositories.account.AccountRepository;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountServiceImpl implements AccountService {

    private final AccountRepository accounts;

    @Override
    public Set<AccountBalanceId> findOurOwn(Set<AccountBalanceId> ids) {
        return accounts.findOurOwn(ids);
    }
}
