package com.example.ledgerclient.models.ledger;

/** What the ledger said about a request. */
public sealed interface LedgerAnswer {

    /** The money moved, now or before. */
    record Recorded() implements LedgerAnswer {}

    /** The money will never move for this transfer. */
    record Refused(Reason reason) implements LedgerAnswer {}

    /** The request is wrong, or not possible now. Nothing changed, and a person has to look at it. */
    record Error(String reason) implements LedgerAnswer {}

    /** Only when the ledger is asked to confirm: it does not have the request, and did not close it. */
    record Missing() implements LedgerAnswer {}

    /** Nobody knows whether the money moved. The same request can be sent again. */
    record NoAnswer(String cause) implements LedgerAnswer {}

    enum Reason {
        INSUFFICIENT_FUNDS,
        CLOSED
    }
}
