package com.example.transfers.models.account;

import com.example.transfers.exception.CurrencyMismatchException;
import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.user.User;
import java.util.List;

/** A customer's account, with the currencies it holds. It has one balance for each. */
public record Account(String id, User user, Bank bank, List<Currency> currencies) {

    public Account {
        currencies = List.copyOf(currencies);
    }

    public void requireCurrency(Currency expected) {
        if (!currencies.contains(expected)) {
            throw new CurrencyMismatchException(id, expected.name());
        }
    }

    /** What it receives when nobody says: its only currency, or, when it holds several, the one that was sent. */
    public Currency receives(Currency sent) {
        return currencies.size() == 1 ? currencies.getFirst() : sent;
    }
}
