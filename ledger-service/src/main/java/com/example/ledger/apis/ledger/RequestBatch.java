package com.example.ledger.apis.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.services.ledger.LedgerService;
import io.grpc.Status;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;

/** Requests that are saved together. */
@Slf4j
record RequestBatch(List<PendingRequest> all) {

    private static final Status NOT_KNOWN = Status.UNAVAILABLE.withDescription("No answer. Send the same request again");
    private static final int MAX_ATTEMPTS = 3;

    boolean isEmpty() {
        return all.isEmpty();
    }

    /** Each caller gets its answer, or a failed call. */
    void save(LedgerService ledger, WriterLock lock) {
        try {
            // A save can fail for a moment, such as when a balance or its row is changed by someone else. Each attempt reads again
            // what is recorded, so no payment is recorded twice.
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                saveUnanswered(all, ledger, lock);
            }
            // One of them may be why the batch fails, so each one goes alone.
            for (PendingRequest request : all) {
                saveUnanswered(List.of(request), ledger, lock);
            }
        } finally {
            fail(NOT_KNOWN);
        }
    }

    /** Does nothing for a caller that has its answer already. */
    void fail(Status status) {
        all.forEach(request -> request.answer().completeExceptionally(status.asRuntimeException()));
    }

    /** Does nothing when nobody waits for an answer. Throws when a further attempt cannot help. */
    private static void saveUnanswered(List<PendingRequest> requests, LedgerService ledger, WriterLock lock) {
        List<PendingRequest> waiting =
                requests.stream().filter(PendingRequest::isWaiting).toList();
        if (waiting.isEmpty()) {
            return;
        }
        try {
            List<LedgerAnswer> answers = ledger.recordAll(
                    lock, waiting.stream().map(PendingRequest::request).toList());
            // An answer that cannot be delivered throws into its own future, so the others get theirs.
            for (int i = 0; i < waiting.size(); i++) {
                waiting.get(i).answer().complete(answers.get(i));
            }
        } catch (RequestFailedException failed) {
            waiting.get(failed.getIndex()).answer().complete(new LedgerAnswer.Wrong(failed));
            // The stack is free again. After any other error, such as no memory, this instance cannot be trusted to go on.
            if (failed.getCause() instanceof Error error && !(error instanceof StackOverflowError)) {
                throw error;
            }
        } catch (WriterLockLostException lost) {
            throw lost;
        } catch (RuntimeException failed) {
            log.warn("{} requests were not saved. The first is {}", waiting.size(), waiting.getFirst().request().clientId(), failed);
            if (!lock.isHeld()) {
                throw new DataAccessResourceFailureException(failed.toString(), failed);
            }
        }
    }
}
