package com.example.ledger.apis.ledger;

import com.example.ledger.database.WriterLock;
import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.exception.RequestFailedException;
import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.exception.WriterLockLostException;
import com.example.ledger.models.ledger.LedgerResult;
import com.example.ledger.services.ledger.LedgerService;
import java.util.Iterator;
import java.util.List;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;

/** Requests that are saved together. */
@Slf4j
record RequestBatch(List<PendingRequest> all) {

    boolean isEmpty() {
        return all.isEmpty();
    }

    /** Each caller gets its answer, or a failed call. */
    void save(LedgerService ledgerService, WriterLock lock, LedgerMetrics metrics) {
        try {
            // Leaves out the callers that do not wait any more.
            List<PendingRequest> waiting =
                    all.stream().filter(PendingRequest::isWaiting).toList();
            if (waiting.isEmpty()) {
                return;
            }
            metrics.batchStarted(waiting.size());
            boolean saved = trySave(waiting, ledgerService, lock, metrics, metrics::batchFailed);
            if (!saved) {
                // One bad request fails the whole batch. Alone, it fails only itself, and is not counted again.
                waiting.stream()
                        .filter(PendingRequest::isWaiting)
                        .forEach(request -> trySave(List.of(request), ledgerService, lock, metrics, _ -> {}));
            }
        } finally {
            fail(UnansweredReason.NOT_SAVED);
        }
    }

    /** Does nothing for a caller that has its answer already. */
    void fail(UnansweredReason reason) {
        all.forEach(request -> request.result().completeExceptionally(new UnansweredException(reason)));
    }

    /** Throws when this instance cannot save any more. */
    private static boolean trySave(
            List<PendingRequest> requests, LedgerService ledgerService, WriterLock lock, LedgerMetrics metrics, Consumer<BatchFailure> onFailure) {
        try {
            Iterator<LedgerResult> results = metrics.timeSave(() -> ledgerService.processAll(
                    lock, requests.stream().map(PendingRequest::command).toList())).iterator();
            // An answer that cannot be delivered throws into its own future, so the others get theirs.
            requests.forEach(request -> request.result().complete(results.next()));
            log.debug("Answered {} requests together", requests.size());
            return true;
        } catch (RequestFailedException failed) {
            requests.get(failed.getIndex()).result().complete(new LedgerResult.WrongRequest(failed));
            // The stack is free again. After any other error, such as no memory, this instance cannot be trusted to go on.
            if (failed.getCause() instanceof Error error && !(error instanceof StackOverflowError)) {
                onFailure.accept(BatchFailure.JAVA_ERROR);
                throw error;
            }
            onFailure.accept(BatchFailure.REQUEST_FAILED);
        } catch (WriterLockLostException lost) {
            onFailure.accept(BatchFailure.LOCK_LOST);
            throw lost;
        } catch (LedgerChangedException changed) {
            onFailure.accept(BatchFailure.BALANCE_CHANGED);
            log.error("Something other than the writer changed a balance. Find out what it was", changed);
        } catch (RuntimeException failed) {
            if (!lock.isHeld()) {
                onFailure.accept(BatchFailure.CONNECTION_LOST);
                // The writer logs it.
                throw new DataAccessResourceFailureException(failed.toString(), failed);
            }
            String first = requests.getFirst().command().request().clientId().id();
            log.atWarn()
                    .addKeyValue("transfer_id", first)
                    .setCause(failed)
                    .log("{} requests were not saved. The first is {}", requests.size(), first);
            onFailure.accept(BatchFailure.SAVE_FAILED);
        } catch (Error error) {
            onFailure.accept(BatchFailure.JAVA_ERROR);
            throw error;
        }
        return false;
    }
}
