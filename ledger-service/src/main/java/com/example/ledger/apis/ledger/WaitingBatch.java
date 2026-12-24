package com.example.ledger.apis.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.models.accountbalance.CachedBalances;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.services.ledger.LedgerService;
import io.grpc.Status;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/** Requests that are saved together. */
@Slf4j
record WaitingBatch(List<WaitingRequest> all) {

    private static final Status NOT_KNOWN = Status.UNAVAILABLE.withDescription("No answer. Send the same request again");

    boolean isEmpty() {
        return all.isEmpty();
    }

    /** Each caller gets its answer, or a failed call. Throws only when this copy cannot go on as the writer. */
    void saveWith(LedgerService ledger, WriterLock lock, CachedBalances cached) {
        try {
            List<LedgerAnswer> answers = ledger.recordAll(
                            lock, cached, all.stream().map(WaitingRequest::request).toList());
            // An answer that cannot be delivered throws into its own future, so the others get theirs.
            for (int i = 0; i < all.size(); i++) {
                all.get(i).answer().complete(answers.get(i));
            }
        } catch (RuntimeException failed) {
            log.error("A batch of {} got no answer", all.size(), failed);
            lock.requireHeld();
        } finally {
            fail(NOT_KNOWN);
        }
    }

    /** Does nothing for a caller that has its answer already. */
    void fail(Status status) {
        all.forEach(waiting -> waiting.answer().completeExceptionally(status.asRuntimeException()));
    }
}
