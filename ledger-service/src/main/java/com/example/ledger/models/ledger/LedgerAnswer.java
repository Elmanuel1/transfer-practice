package com.example.ledger.models.ledger;

import com.example.ledger.exception.WrongRequestException;

public sealed interface LedgerAnswer {

    /** Final. Every repeat gets the same answer. */
    record Recorded() implements LedgerAnswer {}

    /** Final, also when the money arrives later. */
    record Refused(RefusalReason reason) implements LedgerAnswer {}

    /** The ledger does not have the request. It can still arrive. */
    record Missing() implements LedgerAnswer {}

    /** Nobody knows. The caller asks again. */
    record Unanswered(Throwable cause) implements LedgerAnswer {}

    /** Nothing changed, and nothing is cached. */
    record Wrong(WrongRequestException cause) implements LedgerAnswer {}
}
