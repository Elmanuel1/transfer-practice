package com.example.ledger.models.ledger;

import com.example.transfers.models.bank.Bank;

public sealed interface Receiver {

    record Customer(String accountId) implements Receiver {}

    /** The paying bank is the one of ours that will pay them, and not the bank where they have their account. */
    record Outside(OutsideAccount account, Bank payingBank) implements Receiver {}
}
