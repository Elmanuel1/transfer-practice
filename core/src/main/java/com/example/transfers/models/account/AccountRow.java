package com.example.transfers.models.account;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.user.User;

/** What our own tables know about an account. Its balances are in the ledger. */
public record AccountRow(String id, User user, Bank bank) {}
