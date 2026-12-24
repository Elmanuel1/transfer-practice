package com.example.ledger.models.ledger;

public record RefusedTransaction(LedgerTransaction transaction, RefusalReason reason) {}
