package com.example.ledger.services.account;

import com.example.ledger.models.ledger.OutsideAccount;
import com.example.ledger.repositories.account.AccountRepository;
import com.example.transfers.database.DbTransaction;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
class AccountServiceImpl implements AccountService {

    private final AccountRepository accountRepository;

    @Override
    public Map<OutsideAccount, String> findOrOpen(DbTransaction tx, Set<OutsideAccount> wanted, Set<OutsideAccount> toOpen) {
        if (wanted.isEmpty()) {
            return Map.of();
        }
        Map<OutsideAccount, String> known = accountRepository.findIds(wanted);
        Set<OutsideAccount> missing = new HashSet<>(toOpen);
        missing.removeAll(known.keySet());
        if (missing.isEmpty()) {
            return known;
        }
        accountRepository.insertAll(tx, missing);
        return accountRepository.findIds(wanted);
    }
}
