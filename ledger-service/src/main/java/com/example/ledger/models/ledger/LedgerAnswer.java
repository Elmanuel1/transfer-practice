package com.example.ledger.models.ledger;

import com.example.ledger.exception.WrongRequestException;

public sealed interface LedgerAnswer {

    /** Final. Every repeat gets the same answer. */
    record Recorded() implements LedgerAnswer {}

    /** Final, also when the money arrives later. */
    record Refused(RefusalReason reason) implements LedgerAnswer {}

    /** Says that the ledger does not have the request, which can still arrive. */
    record Missing() implements LedgerAnswer {}

    /** Says that nobody knows, so the caller asks again. */
    record Unanswered(Throwable cause) implements LedgerAnswer {}

    /** Nothing changed, and nothing is cached. */
    record Wrong(WrongRequestException cause) implements LedgerAnswer {}
}
