package com.example.transfers.models.accountbalance;

import com.example.transfers.models.currency.Currency;

/** An account has one balance per currency, so both together name a balance. */
public record AccountBalanceId(String accountId, Currency currency) {}
