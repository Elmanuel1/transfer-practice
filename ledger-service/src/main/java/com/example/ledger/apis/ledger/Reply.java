package com.example.ledger.apis.ledger;

import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.generated.Answer;
import com.example.ledger.generated.RecordRequest.RequestCase;
import com.example.ledger.generated.RecordResponse;
import com.example.ledger.models.ledger.LedgerAnswer;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Sends the outcome of one call. A wrong request gets an answer, not a failed call: a caller repeats a failed call. Any
 * other exception fails the call, because a repeat can help.
 */
@Slf4j
@RequiredArgsConstructor
final class Reply implements BiConsumer<@Nullable LedgerAnswer, @Nullable Throwable> {

    private final RequestCase request;
    private final Context call;
    private final StreamObserver<RecordResponse> response;
    private final LedgerMetrics metrics;

    @Override
    public void accept(@Nullable LedgerAnswer answer, @Nullable Throwable failure) {
        // Asked first, because gRPC cancels the call also when its answer is sent.
        boolean callerGone = call.isCancelled();
        try {
            if (answer != null) {
                send(answer, callerGone);
                return;
            }
            // The future wraps what a step of it threw.
            Throwable cause = failure == null ? null : failure.getCause();
            if (cause instanceof WrongRequestException wrong) {
                send(new LedgerAnswer.Wrong(wrong), callerGone);
                return;
            }
            if (!(cause instanceof UnansweredException)) {
                log.error("A call failed", failure);
            }
            response.onError(cause);
            countUnanswered(cause instanceof UnansweredException unanswered ? unanswered.getReason() : UnansweredReason.FAILED, callerGone);
        } catch (RuntimeException | Error broken) {
            // The future of the call would keep this to itself, and the caller would wait until its deadline.
            try {
                response.onError(new UnansweredException(UnansweredReason.FAILED));
            } finally {
                log.error("An answer was not sent", broken);
                countUnanswered(UnansweredReason.FAILED, callerGone);
            }
        }
    }

    // Counts after the caller has its answer, so that a failure in between is not counted twice.
    private void send(LedgerAnswer ledgerAnswer, boolean callerGone) {
        Answer answer = AnswerMapper.toAnswer(ledgerAnswer);
        response.onNext(RecordResponse.newBuilder().setAnswer(answer).build());
        response.onCompleted();
        metrics.answered(request, answer);
        if (callerGone) {
            metrics.unanswered(UnansweredReason.CALLER_GONE);
        }
    }

    private void countUnanswered(UnansweredReason reason, boolean callerGone) {
        metrics.unanswered(callerGone ? UnansweredReason.CALLER_GONE : reason);
    }
}
