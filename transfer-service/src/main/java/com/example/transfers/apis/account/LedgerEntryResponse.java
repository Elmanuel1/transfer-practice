package com.example.transfers.apis.account;

import com.example.ledgerclient.models.ledger.LedgerEntry;
import com.example.transfers.models.currency.Currency;
import java.math.BigDecimal;

record LedgerEntryResponse(String transferId, String description, BigDecimal amount, Currency currency) {

    static LedgerEntryResponse from(LedgerEntry entry) {
        return new LedgerEntryResponse(entry.clientId(), entry.description(), entry.amount(), entry.currency());
    }
}
