package com.example.transfers.apis.quote;

import com.example.transfers.config.StorableText;
import com.example.transfers.models.quote.Counterparty;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** One of our accounts, by its id, or someone outside, by name, account number (an IBAN or a local one) and bank (a BIC). */
record CounterpartyRequest(
        @Nullable @Size(min = 1, max = 64) @StorableText String accountId,
        @Nullable @Pattern(regexp = "(?=.*\\P{javaWhitespace}).*") @Size(max = 140) @StorableText String name,
        @Nullable @Pattern(regexp = "[A-Za-z0-9]{1,34}") String accountNumber,
        @Nullable @Pattern(regexp = "[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?") String bank) {

    @AssertTrue(message = "must be either an accountId, or a name, an accountNumber and a bank")
    boolean isReceiver() {
        return accountId == null
                ? name != null && accountNumber != null && bank != null
                : name == null && accountNumber == null && bank == null;
    }

    Counterparty toCounterparty() {
        return accountId == null
                ? new Counterparty.Outside(Objects.requireNonNull(name), accountNumber, bank)
                : new Counterparty.OurAccount(accountId);
    }
}
