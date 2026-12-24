package com.example.ledger.apis.ledger;

import com.example.ledger.apis.ledger.LedgerQueue.Waiting;
import com.example.ledger.database.WriterLock;
import com.example.ledger.models.accountbalance.RememberedBalances;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.services.ledger.LedgerService;
import io.grpc.Status;
import java.util.List;
import lombok.extern.slf4j.Slf4j;

/** Requests that are saved together. */
@Slf4j
record WaitingGroup(List<Waiting> all) {

    private static final Status NOT_KNOWN = Status.UNAVAILABLE.withDescription("No answer. Send the same request again");

    boolean isEmpty() {
        return all.isEmpty();
    }

    /** Each caller gets its answer, or a failed call. Throws only when this copy is not the writer any more. */
    void saveWith(LedgerService ledger, WriterLock lock, RememberedBalances remembered) {
        try {
            List<LedgerAnswer> answers = ledger.recordAll(
                            lock, remembered, all.stream().map(Waiting::request).toList());
            // An answer that cannot be delivered throws into its own future, so the others get theirs.
            for (int i = 0; i < all.size(); i++) {
                all.get(i).answer().complete(answers.get(i));
            }
        } catch (RuntimeException failed) {
            log.error("A group of {} got no answer", all.size(), failed);
            all.forEach(waiting -> waiting.fail(NOT_KNOWN));
            lock.requireHeld();
        }
    }
}
