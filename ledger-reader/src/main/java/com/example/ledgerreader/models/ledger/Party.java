package com.example.ledgerreader.models.ledger;

import java.util.Optional;

/** Names the other side of a payment, with no details for an account of our own and no bank for a customer. */
public record Party(Optional<String> name, Optional<String> bank, Optional<String> accountNumber) {}
