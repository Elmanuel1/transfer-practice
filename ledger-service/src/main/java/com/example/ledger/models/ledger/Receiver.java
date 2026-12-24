package com.example.ledger.models.ledger;

public sealed interface Receiver {

    record Customer(String accountId) implements Receiver {}

    record Outside(OutsideAccount account) implements Receiver {}
}
