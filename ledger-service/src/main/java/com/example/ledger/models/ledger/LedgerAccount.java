package com.example.ledger.models.ledger;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;
import java.util.Arrays;
import java.util.stream.Stream;

/** A customer's account, or one of our own. Each of our own is for one currency, and its id is in the accounts table. */
public sealed interface LedgerAccount {

    String id();

    record Customer(String id) implements LedgerAccount {}

    /** Money on its way through a bank. */
    record BankClearing(Bank bank, Currency currency) implements LedgerAccount {

        @Override
        public String id() {
            return "bank_clearing_" + bank + "_" + currency;
        }
    }

    /** Stands in for the customer who receives a scheduled payment, until its payment date. */
    record InTransit(Currency currency) implements LedgerAccount {

        @Override
        public String id() {
            return "in_transit_" + currency;
        }
    }

    /** Takes in one currency and pays out another. */
    record Exchange(Currency currency) implements LedgerAccount {

        @Override
        public String id() {
            return "exchange_" + currency;
        }
    }

    record FeeIncome(Currency currency) implements LedgerAccount {

        @Override
        public String id() {
            return "fee_income_" + currency;
        }
    }

    static LedgerAccount of(String id, Currency currency) {
        return Stream.concat(
                        Stream.of(new InTransit(currency), new Exchange(currency), new FeeIncome(currency)),
                        Arrays.stream(Bank.values()).map(bank -> new BankClearing(bank, currency)))
                .filter(ourOwn -> ourOwn.id().equals(id))
                .findFirst()
                .orElseGet(() -> new Customer(id));
    }
}
