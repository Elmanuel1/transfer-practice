package com.example.ledgerclient.models.ledger;

/** What the ledger said about a request. */
public sealed interface LedgerResult {

    /** The money moved, now or before. */
    record Recorded() implements LedgerResult {}

    /** The money will never move for this transfer. */
    record Refused(Reason reason) implements LedgerResult {}

    /** The request is wrong, or not possible now. Nothing changed, and a person has to look at it. */
    record Error(String reason) implements LedgerResult {}

    /** Only when the ledger is asked to confirm: it does not have the request, and did not close it. */
    record Missing() implements LedgerResult {}

    /** Nobody knows whether the money moved. The same request can be sent again. */
    record NoAnswer(String cause) implements LedgerResult {}

    enum Reason {
        INSUFFICIENT_FUNDS,
        CLOSED
    }
}
