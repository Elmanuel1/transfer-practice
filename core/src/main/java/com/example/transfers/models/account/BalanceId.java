package com.example.transfers.models.account;

import com.example.transfers.models.currency.Currency;

/** An account has one balance per currency, so both together name a balance. */
public record BalanceId(String accountId, Currency currency) {}
