package com.example.transfers.models.quote;

import org.jspecify.annotations.Nullable;

/** Who receives the money. The kind decides the route: inside, or through a bank. */
public sealed interface Counterparty {

    record OurAccount(String accountId) implements Counterparty {}

    /** The bank is a BIC. Only a transfer from before we asked for them has no account number and bank. */
    record Outside(String name, @Nullable String accountNumber, @Nullable String bank) implements Counterparty {}
}
