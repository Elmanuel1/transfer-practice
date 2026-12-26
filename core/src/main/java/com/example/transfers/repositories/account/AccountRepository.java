package com.example.transfers.repositories.account;

import com.example.transfers.models.account.AccountRow;

public interface AccountRepository {

    AccountRow findById(String id);
}
