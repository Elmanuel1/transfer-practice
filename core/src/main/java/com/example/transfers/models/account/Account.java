package com.example.transfers.models.account;

import com.example.transfers.exception.CurrencyMismatchException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.user.User;
import java.util.List;

/** A customer's account, with one balance for each currency it holds. */
public record Account(String id, User user, Bank bank, List<Balance> balances) {

    public Account {
        balances = List.copyOf(balances);
    }

    public void requireCurrency(Currency expected) {
        if (balances.stream().map(Balance::currency).noneMatch(expected::equals)) {
            throw new CurrencyMismatchException(id, expected.name());
        }
    }

    /** What it receives when nobody says: its only currency, or, when it holds several, the one that was sent. */
    public Currency receives(Currency sent) {
        return balances.size() == 1 ? balances.getFirst().currency() : sent;
    }
}
