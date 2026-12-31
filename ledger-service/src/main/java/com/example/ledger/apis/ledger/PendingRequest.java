package com.example.ledger.apis.ledger;

import com.example.ledger.models.ledger.LedgerCommand;
import com.example.ledger.models.ledger.LedgerResult;
import io.grpc.Context;
import io.micrometer.core.instrument.Timer;
import java.util.concurrent.CompletableFuture;

/** Holds a command, the caller that waits for its result, and the time since it joined the queue. */
record PendingRequest(LedgerCommand command, CompletableFuture<LedgerResult> result, Context call, Timer.Sample waited) {

    /** Returns false when it has its result, and when the caller has gone or its deadline has passed. */
    boolean isWaiting() {
        return !result.isDone() && !call.isCancelled();
    }
}
