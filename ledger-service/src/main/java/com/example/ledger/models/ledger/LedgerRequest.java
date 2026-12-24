package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.ledger.exception.InvalidLedgerRequestException.Field;
import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.LedgerEntry;
import com.example.transfers.models.ledger.LedgerTransaction;
import com.example.transfers.models.ledger.LedgerTransactionKind;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What one transfer asks the ledger to do at one moment: all of its transactions, or none. */
public record LedgerRequest(String transferId, List<LedgerTransaction> transactions) {

    public LedgerRequest {
        transactions = List.copyOf(transactions);
        if (transactions.isEmpty()) {
            throw new InvalidLedgerRequestException(Field.TRANSACTIONS, transactions.toString());
        }
        for (LedgerTransaction transaction : transactions) {
            boolean startsSomething = transaction.kind() == LedgerTransactionKind.HOLD
                    || transaction.kind() == LedgerTransactionKind.MOVE;
            if (startsSomething != (transaction.resolvesId() == null)) {
                throw new InvalidLedgerRequestException(Field.RESOLVES_ID, transaction.id());
            }
            if (transaction.entries().stream().anyMatch(entry -> entry.amount().signum() == 0)) {
                throw new InvalidLedgerRequestException(Field.AMOUNT, transaction.id());
            }
        }
    }

    public List<String> transactionIds() {
        return transactions.stream().map(LedgerTransaction::id).toList();
    }

    public List<String> resolvedIds() {
        return transactions.stream()
                .map(LedgerTransaction::resolvesId)
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * Throws when a transaction does not match what it resolves. Without this check, one transfer could spend money that
     * is held for another: the balance knows only the sum of all holds.
     */
    public void checkAgainst(List<LedgerTransaction> resolved) {
        Map<String, LedgerTransaction> known = Stream.concat(transactions.stream(), resolved.stream())
                .collect(Collectors.toMap(LedgerTransaction::id, Function.identity(), (first, second) -> first));
        for (LedgerTransaction transaction : transactions) {
            String resolvesId = transaction.resolvesId();
            if (resolvesId != null
                    && (!known.containsKey(resolvesId) || !transaction.matches(known.get(resolvesId)))) {
                throw new InvalidLedgerRequestException(Field.RESOLVES_ID, resolvesId);
            }
        }
    }

    public Set<AccountBalanceId> balanceIds() {
        return transactions.stream()
                .flatMap(transaction -> transaction.entries().stream())
                .map(entry -> new AccountBalanceId(entry.accountId(), entry.currency()))
                .collect(Collectors.toCollection(HashSet::new));
    }

    /** The accounts of this request that are not among these balances. */
    public Set<AccountBalanceId> accountsWithout(List<AccountBalance> balances) {
        Set<AccountBalanceId> others = balanceIds();
        others.removeAll(balances.stream().map(AccountBalance::id).toList());
        return others;
    }

    /**
     * Whether the sender has the money. Only a request that takes money can have too little: one that finishes a hold spends
     * what is already set aside.
     */
    public boolean senderHasEnough(List<AccountBalance> balances) {
        // A hold that adds money would lower the sum of all holds, and so free the money of another transfer.
        for (LedgerTransaction transaction : transactions) {
            if (transaction.kind() == LedgerTransactionKind.HOLD
                    && balances.stream().anyMatch(balance ->
                            transaction.amountFor(balance.id()).signum() > 0)) {
                throw new InvalidLedgerRequestException(Field.AMOUNT, transaction.id());
            }
        }
        try {
            newBalances(balances);
            return true;
        } catch (InsufficientFundsException tooLittle) {
            if (transactions.stream().anyMatch(transaction -> transaction.resolvesId() != null)) {
                throw new InvalidLedgerRequestException(transferId, tooLittle);
            }
            return false;
        }
    }

    /** What the sender has after this request, and the receiver when that is a customer too. */
    public List<AccountBalance> newBalances(List<AccountBalance> balances) {
        return balances.stream().map(balance -> balance.afterAll(transactions)).toList();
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
