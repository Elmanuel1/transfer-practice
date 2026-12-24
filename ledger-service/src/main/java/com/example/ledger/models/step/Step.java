package com.example.ledger.models.step;

import com.example.ledger.exception.InvalidStepException;
import com.example.ledger.exception.InvalidStepException.Field;
import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransaction;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** What one transfer asks the ledger to do at one moment: all of its transactions, or none. */
public record Step(String transferId, List<LedgerTransaction> transactions) {

    public Step {
        transactions = List.copyOf(transactions);
        if (transactions.isEmpty()) {
            throw new InvalidStepException(Field.TRANSACTIONS, transactions.toString());
        }
    }

    public List<String> transactionIds() {
        return transactions.stream().map(LedgerTransaction::id).toList();
    }

    public Set<AccountBalanceId> balanceIds() {
        return transactions.stream()
                .flatMap(transaction -> transaction.entries().stream())
                .map(entry -> new AccountBalanceId(entry.accountId(), entry.currency()))
                .collect(Collectors.toSet());
    }

    /**
     * The balances once this step is recorded, or empty when one has too little money. Only a step that takes money can
     * have too little: one that finishes a hold spends what is already set aside.
     */
    public Optional<List<AccountBalance>> applyTo(List<AccountBalance> balances) {
        try {
            return Optional.of(balances.stream()
                    .map(balance -> balance.afterAll(transactions))
                    .toList());
        } catch (InsufficientFundsException tooLittle) {
            if (transactions.stream().anyMatch(transaction -> transaction.resolvesId() != null)) {
                throw new InvalidStepException(transferId, tooLittle);
            }
            return Optional.empty();
        }
    }

    /** The order of the entries does not count. */
    public boolean isSameAs(List<LedgerTransaction> recorded) {
        return sorted(transactions).equals(sorted(recorded));
    }

    private static Set<LedgerTransaction> sorted(List<LedgerTransaction> transactions) {
        return transactions.stream()
                .map(transaction -> new LedgerTransaction(
                        transaction.id(),
                        transaction.transferId(),
                        transaction.kind(),
                        transaction.resolvesId(),
                        transaction.currency(),
                        transaction.entries().stream()
                                .sorted(Comparator.comparing(LedgerEntry::accountId).thenComparing(LedgerEntry::amount))
                                .toList()))
                .collect(Collectors.toSet());
    }
}
