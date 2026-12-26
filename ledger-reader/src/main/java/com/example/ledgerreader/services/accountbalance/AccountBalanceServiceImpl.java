package com.example.ledgerreader.services.accountbalance;

import com.example.ledgerreader.models.accountbalance.AccountBalance;
import com.example.ledgerreader.repositories.accountbalance.AccountBalanceRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountBalanceServiceImpl implements AccountBalanceService {

    private final AccountBalanceRepository balances;

    @Override
    public List<AccountBalance> findAll(String accountId, boolean withPosted) {
        return withPosted ? balances.findAllWithPosted(accountId) : balances.findAll(accountId);
    }
}
