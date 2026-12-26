package com.example.ledger.apis.ledger;

import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.models.ledger.LedgerRequest;
import io.grpc.Context;
import java.util.concurrent.CompletableFuture;

/** A request, and the caller that waits for its answer. */
record PendingRequest(LedgerRequest request, CompletableFuture<LedgerAnswer> answer, Context call) {

    /** Not when it has its answer, and not when the caller has gone or its deadline has passed. */
    boolean isWaiting() {
        return !answer.isDone() && !call.isCancelled();
    }
}
