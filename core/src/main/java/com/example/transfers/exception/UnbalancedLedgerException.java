package com.example.transfers.exception;

import java.math.BigDecimal;

public class UnbalancedLedgerException extends RuntimeException {

    public UnbalancedLedgerException(String ledgerTransactionId, BigDecimal total) {
        super("Ledger transaction %s adds up to %s or mixes currencies".formatted(ledgerTransactionId, total));
    }
}
