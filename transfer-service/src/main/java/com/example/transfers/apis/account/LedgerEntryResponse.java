package com.example.transfers.apis.account;

import com.example.transfers.models.currency.Currency;
import com.example.transfers.models.ledger.PostedEntry;
import java.math.BigDecimal;

record LedgerEntryResponse(String transferId, BigDecimal amount, Currency currency) {

    static LedgerEntryResponse from(PostedEntry entry) {
        return new LedgerEntryResponse(entry.transferId(), entry.amount(), entry.currency());
    }
}
