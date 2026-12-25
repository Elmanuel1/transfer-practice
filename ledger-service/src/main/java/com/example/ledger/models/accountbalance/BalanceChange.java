package com.example.ledger.models.accountbalance;


/** Both are the same when a request names the customer and leaves the money as it is. */
public record BalanceChange(AccountBalance before, AccountBalance after) {}
