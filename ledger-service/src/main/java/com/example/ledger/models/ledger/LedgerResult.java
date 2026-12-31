package com.example.ledger.models.ledger;

import com.example.ledger.exception.WrongRequestException;

public sealed interface LedgerResult {

    /** Final. Every repeat gets the same answer. */
    record Recorded() implements LedgerResult {}

    /** Final, also when the money arrives later. */
    record Refused(RefusalReason reason) implements LedgerResult {}

    /** Says that the ledger does not have the request, which can still arrive. */
    record Missing() implements LedgerResult {}

    /** Says that nobody knows, so the caller asks again. */
    record Unanswered(Throwable cause) implements LedgerResult {}

    /** Nothing changed, and nothing is cached. */
    record WrongRequest(WrongRequestException cause) implements LedgerResult {}
}
