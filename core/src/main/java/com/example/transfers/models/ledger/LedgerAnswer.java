package com.example.transfers.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalanceId;

/** What the ledger did with a request to move money. */
public sealed interface LedgerAnswer {

    record Recorded() implements LedgerAnswer {}

    /** Nothing was saved. */
    record InsufficientFunds(AccountBalanceId balance) implements LedgerAnswer {}
}
