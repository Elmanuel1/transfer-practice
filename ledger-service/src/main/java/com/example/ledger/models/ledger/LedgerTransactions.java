package com.example.ledger.models.ledger;

import com.example.ledger.exception.DifferentAmountsException;
import com.example.transfers.models.accountbalance.AccountBalance;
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

    public AccountBalance applyTo(AccountBalance before) {
        AccountBalance after = before;
        for (LedgerTransaction transaction : all) {
            after = transaction.applyTo(after);
        }
        return after;
    }

    /** Whether these are recorded already. The same ids with anything else in them are an error. */
    public boolean areAmong(List<LedgerTransaction> recorded) {
        Set<LedgerTransaction> sameIds = recorded.stream()
                .filter(transaction -> ids().contains(transaction.id()))
                .collect(Collectors.toSet());
        if (!sameIds.isEmpty() && !sameIds.equals(Set.copyOf(all))) {
            throw new DifferentAmountsException(all.getFirst().transferId());
        }
        return !sameIds.isEmpty();
    }
}
