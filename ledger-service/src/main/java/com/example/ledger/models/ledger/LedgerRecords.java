package com.example.ledger.models.ledger;

import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** What the ledger has for some transfers. The refusals are by the id of the transfer. */
public record LedgerRecords(Set<LedgerTransaction> transactions, Map<String, RefusalReason> refusals) {

    public LedgerRecords {
        transactions = Set.copyOf(transactions);
        refusals = Map.copyOf(refusals);
    }

    /** A post names no customer. The hold that it finishes does. */
    public Set<AccountBalanceId> customers() {
        return transactions.stream()
                .flatMap(transaction -> transaction.customers().stream())
                .collect(Collectors.toSet());
    }
}
