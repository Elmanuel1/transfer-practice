package com.example.ledger.apis.ledger;

import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerQuestion;
import io.grpc.Context;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.CompletableFuture;

/** A question about a request, the caller that waits for its answer, and the time since it joined the queue. */
record PendingRequest(LedgerQuestion question, CompletableFuture<LedgerAnswer> answer, Context call, Timer.Sample waited) {

    /** Not when it has its answer, and not when the caller has gone or its deadline has passed. */
    boolean isWaiting() {
        return !answer.isDone() && !call.isCancelled();
    }
}
