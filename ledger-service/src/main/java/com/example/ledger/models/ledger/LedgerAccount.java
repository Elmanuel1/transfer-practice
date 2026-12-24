package com.example.ledger.models.ledger;

import com.example.transfers.models.bank.Bank;
import java.util.Arrays;
import java.util.stream.Stream;

/** Each has a row in the accounts table. The currency is with the money, and not with the account. */
public sealed interface LedgerAccount {

    String id();

    record Customer(String id) implements LedgerAccount {}

    /** Someone whom a bank pays. No money moves on it: it says who the other side is. */
    record Outside(String id) implements LedgerAccount {}

    /** Money that this bank has paid for us, or will be paid back. */
    record BankClearing(Bank bank) implements LedgerAccount {

        @Override
        public String id() {
            return "bank_clearing_" + bank;
        }
    }

    /** Money that has left the sender, and has not reached the receiver. */
    record InTransit() implements LedgerAccount {

        @Override
        public String id() {
            return "in_transit";
        }
    }

    /** Takes in one currency and pays out another. */
    record Exchange() implements LedgerAccount {

        @Override
        public String id() {
            return "exchange";
        }
    }

    record FeeIncome() implements LedgerAccount {

        @Override
        public String id() {
            return "fee_income";
        }
    }

    /** One of our own, or else a customer. */
    static LedgerAccount of(String id) {
        return Stream.concat(
                        Stream.of(new InTransit(), new Exchange(), new FeeIncome()),
                        Arrays.stream(Bank.values()).map(BankClearing::new))
                .filter(ourOwn -> ourOwn.id().equals(id))
                .findFirst()
                .orElseGet(() -> new Customer(id));
    }
}
