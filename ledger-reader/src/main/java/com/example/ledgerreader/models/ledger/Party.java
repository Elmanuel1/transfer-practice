package com.example.ledgerreader.models.ledger;

import java.util.Optional;

/** The other side of a payment. An account of our own has no details, and a customer has no bank. */
public record Party(Optional<String> name, Optional<String> bank, Optional<String> accountNumber) {}
