package com.example.transfers.services.account;

import com.example.transfers.models.account.Account;
import com.example.transfers.repositories.account.AccountRepository;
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
}
