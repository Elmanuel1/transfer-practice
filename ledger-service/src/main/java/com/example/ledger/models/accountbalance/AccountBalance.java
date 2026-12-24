package com.example.ledger.models.accountbalance;

import com.example.ledger.models.ledger.LedgerAccount;
import com.example.ledger.models.ledger.LedgerTransaction;
import com.example.transfers.models.accountbalance.AccountBalanceId;
import java.math.BigDecimal;
import java.util.List;

/** The money of one customer in one currency. */
public record AccountBalance(AccountBalanceId id, BigDecimal balance) {

    public AccountBalance {
        balance = id.currency().exact(balance);
    }

    /** The balance once these are recorded, below zero when there is too little money. */
    public AccountBalance after(List<LedgerTransaction> transactions) {
        LedgerAccount account = new LedgerAccount.Customer(id.accountId());
        BigDecimal result = balance;
        for (LedgerTransaction transaction : transactions) {
            if (transaction.amount().currency() == id.currency()) {
                BigDecimal value = transaction.amount().value();
                result = transaction.from().equals(account) ? result.subtract(value) : result;
                result = transaction.to().equals(account) ? result.add(value) : result;
            }
        }
        return new AccountBalance(id, result);
    }

    public boolean isOverdrawn() {
        return balance.signum() < 0;
    }
}
