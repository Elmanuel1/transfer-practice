package com.example.ledger.apis.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.services.ledger.LedgerService;
import io.grpc.Status;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/** Requests that are saved together. */
@Slf4j
record RequestBatch(List<PendingRequest> all) {

    private static final Status NOT_KNOWN = Status.UNAVAILABLE.withDescription("No answer. Send the same request again");
    private static final int MAX_TRIES = 3;

    boolean isEmpty() {
        return all.isEmpty();
    }

    /** Each caller gets its answer, or a failed call. When the batch cannot be saved, its requests are saved one at a time. */
    void save(LedgerService ledger, WriterLock lock) {
        try {
            int tries = 0;
            do {
                trySave(waiting(), ledger, lock);
                tries++;
            } while (tries < MAX_TRIES && !waiting().isEmpty() && lock.isHeld());

            for (PendingRequest request : waiting()) {
                if (!request.isWaiting() || !lock.isHeld()) {
                    continue;
                }
                trySave(List.of(request), ledger, lock);
                if (!request.answer().isDone()) {
                    log.error("The request of {} cannot be saved, also not alone", request.request().clientId());
                }
            }
        } finally {
            fail(NOT_KNOWN);
        }
    }

    /** Does nothing for a caller that has its answer already. */
    void fail(Status status) {
        all.forEach(request -> request.answer().completeExceptionally(status.asRuntimeException()));
    }

    private List<PendingRequest> waiting() {
        return all.stream().filter(PendingRequest::isWaiting).toList();
    }

    private static void trySave(List<PendingRequest> requests, LedgerService ledger, WriterLock lock) {
        if (requests.isEmpty()) {
            return;
        }
        try {
            List<LedgerAnswer> answers = ledger.recordAll(
                    lock, requests.stream().map(PendingRequest::request).toList());
            // An answer that cannot be delivered throws into its own future, so the others get theirs.
            for (int i = 0; i < requests.size(); i++) {
                requests.get(i).answer().complete(answers.get(i));
            }
        } catch (RequestFailedException failed) {
            requests.get(failed.getIndex()).answer().complete(new LedgerAnswer.Wrong(failed));
            // The stack is free again. After any other error, such as no memory, this instance cannot be trusted to go on.
            if (failed.getCause() instanceof Error error && !(error instanceof StackOverflowError)) {
                throw error;
            }
        } catch (RuntimeException failed) {
            log.warn("{} requests were not saved", requests.size(), failed);
        }
    }
}
