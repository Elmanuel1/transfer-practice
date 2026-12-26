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
        try {
            if (answer != null) {
                send(answer);
                return;
            }
            // The future wraps what a step of it threw.
            Throwable cause = failure == null ? null : failure.getCause();
            if (cause instanceof WrongRequestException wrong) {
                send(new LedgerAnswer.Wrong(wrong));
                return;
            }
            if (cause instanceof UnansweredException unanswered) {
                countUnanswered(unanswered.getReason());
                response.onError(cause);
                return;
            }
            log.error("A call failed", failure);
            countUnanswered(UnansweredReason.FAILED);
            response.onError(cause);
        } catch (RuntimeException | Error broken) {
            // The future of the call would keep this to itself, and the caller would wait until its deadline.
            try {
                countUnanswered(UnansweredReason.FAILED);
                response.onError(new UnansweredException(UnansweredReason.FAILED));
            } finally {
                log.error("An answer was not sent", broken);
            }
        }
    }

    private void send(LedgerAnswer ledgerAnswer) {
        Answer answer = AnswerMapper.toAnswer(ledgerAnswer);
        metrics.answered(request, answer);
        if (call.isCancelled()) {
            metrics.unanswered(UnansweredReason.CALLER_GONE);
        }
        response.onNext(RecordResponse.newBuilder().setAnswer(answer).build());
        response.onCompleted();
    }

    private void countUnanswered(UnansweredReason reason) {
        metrics.unanswered(call.isCancelled() ? UnansweredReason.CALLER_GONE : reason);
    }
}
