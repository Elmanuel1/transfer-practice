package com.example.ledgerclient.models.ledger;

public sealed interface Receiver {

    record Customer(String accountId) implements Receiver {}

    /** Someone who is not our customer. */
    record Outside(String name, String bank, String accountNumber) implements Receiver {}
}
