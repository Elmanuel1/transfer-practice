package com.example.ledger.models.ledger;

import com.example.ledger.exception.UnknownAccountException;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** The ledger transactions of one request, in the order in which they apply. */
public record LedgerTransactions(List<LedgerTransaction> all) {

    public LedgerTransactions {
        all = List.copyOf(all);
    }

    public List<String> ids() {
        return all.stream().map(LedgerTransaction::id).toList();
    }

    /** The sender, and the receiver when that is a customer who gets the money now. */
    public Set<AccountBalanceId> customers() {
        return all.stream()
                .flatMap(transaction -> transaction.customers().stream())
                .collect(Collectors.toSet());
    }

    public void requireKnown(List<AccountBalance> found) {
        Set<AccountBalanceId> unknown = new HashSet<>(customers());
        found.stream().map(AccountBalance::id).forEach(unknown::remove);
        if (!unknown.isEmpty()) {
            throw new UnknownAccountException(unknown);
        }
    }

    public AccountBalance applyTo(AccountBalance before) {
        AccountBalance after = before;
        for (LedgerTransaction transaction : all) {
            after = transaction.applyTo(after);
        }
        return after;
    }

    public boolean isSameAs(List<LedgerTransaction> recorded) {
        return Set.copyOf(all).equals(Set.copyOf(recorded));
    }
}
