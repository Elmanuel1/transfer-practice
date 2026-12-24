package com.example.ledger.models.ledger;

import com.example.ledger.exception.InvalidLedgerRequestException;
import com.example.transfers.exception.InsufficientFundsException;
import com.example.transfers.models.accountbalance.AccountBalance;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import com.example.transfers.models.ledger.LedgerTransaction;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/** What one transfer asks the ledger to do at one moment: all of its transactions, or none. */
public record LedgerRequest(String transferId, List<LedgerTransaction> transactions) {

    public LedgerRequest {
        transactions = List.copyOf(transactions);
    }

    public List<String> transactionIds() {
        return transactions.stream().map(LedgerTransaction::id).toList();
    }

    public List<String> parentIds() {
        return transactions.stream()
                .map(LedgerTransaction::parentLedgerTransactionId)
                .filter(Objects::nonNull)
                .toList();
    }

    public Set<AccountBalanceId> accounts() {
        return transactions.stream()
                .flatMap(transaction -> transaction.entries().stream())
                .map(entry -> new AccountBalanceId(entry.accountId(), entry.currency()))
                .collect(Collectors.toSet());
    }

    public boolean isSameAs(List<LedgerTransaction> recorded) {
        return Set.copyOf(transactions).equals(Set.copyOf(recorded));
    }

    /** Throws for a request that finishes a hold: a refusal is for good, and would block that hold. */
    public boolean senderHasEnough(List<AccountBalance> customers) {
        try {
            newBalances(customers);
            return true;
        } catch (InsufficientFundsException tooLittle) {
            if (!parentIds().isEmpty()) {
                throw new InvalidLedgerRequestException(transferId, tooLittle);
            }
            return false;
        }
    }

    /** What the sender has after this request, and the receiver when that is a customer too. */
    public List<AccountBalance> newBalances(List<AccountBalance> customers) {
        return customers.stream().map(balance -> balance.afterAll(transactions)).toList();
    }
}
