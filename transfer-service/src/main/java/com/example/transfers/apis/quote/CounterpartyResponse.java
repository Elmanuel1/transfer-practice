package com.example.transfers.apis.quote;

import com.example.transfers.models.quote.Counterparty;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.NON_NULL)
record CounterpartyResponse(
        @Nullable String accountId, @Nullable String name, @Nullable String accountNumber, @Nullable String bank) {

    static CounterpartyResponse from(Counterparty counterparty) {
        return switch (counterparty) {
            case Counterparty.OurAccount(String accountId) -> new CounterpartyResponse(accountId, null, null, null);
            case Counterparty.Outside outside ->
                new CounterpartyResponse(null, outside.name(), outside.accountNumber(), outside.bank());
        };
    }
}
