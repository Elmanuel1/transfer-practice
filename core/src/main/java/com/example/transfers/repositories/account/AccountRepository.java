package com.example.transfers.repositories.account;

import com.example.transfers.models.account.Account;

public interface AccountRepository {

    Account findById(String id);
}
