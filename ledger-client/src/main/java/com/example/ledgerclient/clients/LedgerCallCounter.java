package com.example.ledgerclient.clients;

import com.example.ledgerclient.models.ledger.LedgerAnswer;
import com.example.transfers.config.Metrics;
import java.util.List;

/** Counts what this app got from the ledger, by call and result. */
class LedgerCallCounter {

    static final String FIND_BALANCES = "FindBalances";
    static final String FIND_POSTED_BALANCES = "FindPostedBalances";
    static final String FIND_ENTRIES = "FindEntries";
    static final String ANSWERED = "answered";
    static final String ERROR = "error";
    static final String NO_ANSWER = "no_answer";
    static final String BREAKER_OPEN = "breaker_open";

    private static final String RECORD = "Record";
    private static final String RECORDED = "recorded";
    private static final String REFUSED = "refused";

    private final Metrics metrics;

    LedgerCallCounter(Metrics metrics) {
        this.metrics = metrics;
        // The monitoring can tell zero from missing only when they are all there from the start.
        List.of(RECORDED, REFUSED, ERROR, NO_ANSWER, BREAKER_OPEN).forEach(result -> count(RECORD, result, 0));
        List.of(FIND_BALANCES, FIND_POSTED_BALANCES, FIND_ENTRIES)
                .forEach(call -> List.of(ANSWERED, ERROR, NO_ANSWER, BREAKER_OPEN).forEach(result -> count(call, result, 0)));
    }

    void answered(LedgerAnswer answer) {
        count(
                RECORD,
                switch (answer) {
                    case LedgerAnswer.Recorded ignored -> RECORDED;
                    case LedgerAnswer.Refused ignored -> REFUSED;
                    case LedgerAnswer.Error ignored -> ERROR;
                    case LedgerAnswer.NoAnswer ignored -> NO_ANSWER;
                },
                1);
    }

    void notRecorded() {
        count(RECORD, BREAKER_OPEN, 1);
    }

    void read(String call, String result) {
        count(call, result, 1);
    }

    private void count(String call, String result, int calls) {
        metrics.counter("ledger.calls", "What this app got from the ledger", "call", call, "result", result).increment(calls);
    }
}
