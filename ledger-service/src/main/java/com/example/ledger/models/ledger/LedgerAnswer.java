package com.example.ledger.models.ledger;

import com.example.ledger.exception.WrongRequestException;

public sealed interface LedgerAnswer {

    /** Final. Every repeat gets the same answer. */
    record Recorded() implements LedgerAnswer {}

    /** Final, also when the money arrives later. */
    record Refused(RefusalReason reason) implements LedgerAnswer {}

    /** Nothing changed, and nothing is remembered. */
    record Wrong(WrongRequestException cause) implements LedgerAnswer {}
}
