package com.example.ledger.models.ledger;

import com.example.transfers.models.bank.Bank;
import com.example.transfers.models.currency.Currency;

public sealed interface Receiver {

    record Customer(String accountId) implements Receiver {}

    /** Someone outside, whom this bank pays. */
    record AtBank(Bank bank) implements Receiver {}

    /** Stands in for the receiver while the money is held: nothing of a receiving customer is held. */
    default LedgerAccount whileHeld(Currency currency) {
        return switch (this) {
            case Customer _ -> new LedgerAccount.InTransit(currency);
            case AtBank(Bank bank) -> new LedgerAccount.BankClearing(bank, currency);
        };
    }
}
