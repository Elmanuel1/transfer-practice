package com.example.ledger.models.ledger;

/** The final answer for a request. Every repeat gets the same one. */
public sealed interface LedgerAnswer {

    record Recorded() implements LedgerAnswer {}

    record Refused(RefusalReason reason) implements LedgerAnswer {}
}
