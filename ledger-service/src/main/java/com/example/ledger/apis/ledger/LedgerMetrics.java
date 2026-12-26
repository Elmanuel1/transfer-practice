package com.example.ledger.apis.ledger;

import com.example.ledger.exception.LedgerChangedException;
import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.generated.Answer;
import com.example.ledger.generated.Outcome;
import com.example.ledger.generated.Reason;
import com.example.ledger.generated.RecordRequest.RequestCase;
import com.example.ledger.models.ledger.LedgerAnswer;
import com.example.transfers.config.Metrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.Timer;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

// No tag has an id, because the monitoring stores each new value of a tag apart.
/** Counts and times what the ledger does. */
@Component
class LedgerMetrics {

    private static final Map<Reason, Outcome> ANSWERS = Map.of(
            Reason.REASON_UNSPECIFIED, Outcome.OUTCOME_RECORDED,
            Reason.REASON_INSUFFICIENT_FUNDS, Outcome.OUTCOME_REFUSED,
            Reason.REASON_CLOSED, Outcome.OUTCOME_REFUSED,
            Reason.REASON_DIFFERENT_AMOUNTS, Outcome.OUTCOME_ERROR,
            Reason.REASON_UNKNOWN_ACCOUNT, Outcome.OUTCOME_ERROR,
            Reason.REASON_INVALID_REQUEST, Outcome.OUTCOME_ERROR);

    static final String RECORD = "Record";
    static final String CONFIRM = "Confirm";

    private final Metrics metrics;
    private final Timer queueDuration;
    private final DistributionSummary batchSize;
    private final Timer saved;
    private final Timer refusedByCheck;
    private final Timer failed;

    LedgerMetrics(Metrics metrics) {
        this.metrics = metrics;
        queueDuration = metrics.timer("ledger.queue.duration", "How long a request waited before its batch");
        batchSize = metrics.distribution("ledger.batch.size", "Requests that are saved together");
        saved = saveDuration("saved");
        refusedByCheck = saveDuration("refused_by_check");
        failed = saveDuration("failed");
        // The monitoring can tell zero from missing only when they are all there from the start.
        for (RequestCase request : RequestCase.values()) {
            ANSWERS.forEach((reason, outcome) -> {
                requests(RECORD, request, outcome, reason);
                requests(CONFIRM, request, outcome, reason);
            });
            requests(CONFIRM, request, Outcome.OUTCOME_MISSING, Reason.REASON_UNSPECIFIED);
        }
        for (UnansweredReason reason : UnansweredReason.values()) {
            unansweredRequests(reason);
        }
        for (BatchFailure reason : BatchFailure.values()) {
            batchFailures(reason);
        }
    }

    void answered(String call, RequestCase request, Answer answer) {
        requests(call, request, answer.getOutcome(), answer.getReason()).increment();
    }

    /** Counts one request of a call to confirm. */
    void confirmed(RequestCase request, LedgerAnswer answer, boolean callerGone) {
        if (answer instanceof LedgerAnswer.Unanswered(Throwable cause)) {
            UnansweredReason reason = cause instanceof UnansweredException unanswered ? unanswered.getReason() : UnansweredReason.FAILED;
            unanswered(callerGone ? UnansweredReason.CALLER_GONE : reason);
            return;
        }
        answered(CONFIRM, request, AnswerMapper.toAnswer(answer));
        if (callerGone) {
            unanswered(UnansweredReason.CALLER_GONE);
        }
    }

    void unanswered(UnansweredReason reason) {
        unansweredRequests(reason).increment();
    }

    void watchQueue(Supplier<Number> size, Supplier<Boolean> isOpen) {
        metrics.value("ledger.queue.size", "Requests that wait to be saved", size);
        metrics.value("ledger.writer.active", "1 when this instance is the writer, and 0 when not", () -> isOpen.get() ? 1 : 0);
    }

    void leftQueue(Timer.Sample waited) {
        waited.stop(queueDuration);
    }

    void batchStarted(int requests) {
        batchSize.record(requests);
    }

    void batchFailed(BatchFailure reason) {
        batchFailures(reason).increment();
    }

    <T> T timeSave(Supplier<T> save) {
        Timer.Sample started = Timer.start();
        Timer result = failed;
        try {
            T answers = save.get();
            result = saved;
            return answers;
        } catch (LedgerChangedException | DataIntegrityViolationException refused) {
            result = refusedByCheck;
            throw refused;
        } finally {
            started.stop(result);
        }
    }

    private Counter requests(String call, RequestCase request, Outcome outcome, Reason reason) {
        return metrics.counter(
                "ledger.requests",
                "Requests that got an answer",
                "call", call,
                "request", tag(request),
                "outcome", tag(outcome).replace("outcome_", ""),
                "reason", reason == Reason.REASON_UNSPECIFIED ? "none" : tag(reason).replace("reason_", ""));
    }

    private Counter unansweredRequests(UnansweredReason reason) {
        return metrics.counter("ledger.requests.unanswered", "Requests whose caller got no answer", "reason", tag(reason));
    }

    private Counter batchFailures(BatchFailure reason) {
        return metrics.counter("ledger.batch.failures", "Batches that were not confirmed as saved", "reason", tag(reason));
    }

    private Timer saveDuration(String result) {
        return metrics.timer("ledger.save.duration", "How long a save took", "result", result);
    }

    private static String tag(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
