package com.example.ledger.apis.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.ledger.services.ledger.LedgerService;
import io.grpc.Status;
import java.util.Iterator;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;

/** Requests that are saved together. */
@Slf4j
record RequestBatch(List<PendingRequest> all) {

    private static final Status NOT_KNOWN = Status.UNAVAILABLE.withDescription("No answer. Send the same request again");

    boolean isEmpty() {
        return all.isEmpty();
    }

    /** Each caller gets its answer, or a failed call. */
    void save(LedgerService ledger, WriterLock lock) {
        try {
            saveUnanswered(all, ledger, lock);
            // When the batch was not saved, each request goes alone, so that a bad one fails only itself.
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

    /** Does nothing when nobody waits for an answer. Throws when this instance cannot save any more. */
    private static void saveUnanswered(List<PendingRequest> requests, LedgerService ledger, WriterLock lock) {
        List<PendingRequest> waiting =
                requests.stream().filter(PendingRequest::isWaiting).toList();
        if (waiting.isEmpty()) {
            return;
        }
        try {
            Iterator<LedgerAnswer> answers = ledger.recordAll(
                    lock, waiting.stream().map(PendingRequest::request).toList()).iterator();
            // An answer that cannot be delivered throws into its own future, so the others get theirs.
            waiting.forEach(request -> request.answer().complete(answers.next()));
        } catch (RequestFailedException failed) {
            waiting.get(failed.getIndex()).answer().complete(new LedgerAnswer.Wrong(failed));
            // The stack is free again. After any other error, such as no memory, this instance cannot be trusted to go on.
            if (failed.getCause() instanceof Error error && !(error instanceof StackOverflowError)) {
                throw error;
            }
        } catch (WriterLockLostException lost) {
            throw lost;
        } catch (LedgerChangedException changed) {
            log.error("Something other than the writer changed a balance. Find out what it was", changed);
        } catch (RuntimeException failed) {
            log.warn("{} requests were not saved. The first is {}", waiting.size(), waiting.getFirst().request().clientId(), failed);
            if (!lock.isHeld()) {
                throw new DataAccessResourceFailureException(failed.toString(), failed);
            }
        }
    }
}
