package com.example.ledger.apis.ledger;

import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.generated.Answer;
import com.example.ledger.generated.RecordRequest;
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

    private static final String TRANSFER_ID = "transfer_id";

    private final RecordRequest request;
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
            response.onError(cause);
            if (!(cause instanceof UnansweredException)) {
                log.atError().addKeyValue(TRANSFER_ID, transferId()).setCause(failure).log("A call failed");
            }
            log.atDebug().addKeyValue(TRANSFER_ID, transferId()).log("No answer for {}: {}", request.getRequestCase(), String.valueOf(cause));
            countUnanswered(cause instanceof UnansweredException unanswered ? unanswered.getReason() : UnansweredReason.FAILED, callerGone);
        } catch (RuntimeException | Error broken) {
            // The future of the call would keep this to itself, and the caller would wait until its deadline.
            try {
                response.onError(new UnansweredException(UnansweredReason.FAILED));
            } finally {
                log.atError().addKeyValue(TRANSFER_ID, transferId()).setCause(broken).log("An answer was not sent");
                countUnanswered(UnansweredReason.FAILED, callerGone);
            }
        }
    }

    // Counts after the caller has its answer, so that a failure in between is not counted twice.
    private void send(LedgerAnswer ledgerAnswer, boolean callerGone) {
        try {
            Answer answer = AnswerMapper.toAnswer(ledgerAnswer);
            response.onNext(RecordResponse.newBuilder().setAnswer(answer).build());
            response.onCompleted();
            metrics.answered(request.getRequestCase(), answer);
            if (callerGone) {
                metrics.unanswered(UnansweredReason.CALLER_GONE);
            }
        } finally {
            // Also when the answer did not reach the caller, because the money has moved all the same.
            String asked = request.getRequestCase().name();
            String id = transferId();
            switch (ledgerAnswer) {
                case LedgerAnswer.Recorded _ -> log.atInfo().addKeyValue(TRANSFER_ID, id).log("Recorded {} of {}", asked, id);
                case LedgerAnswer.Refused refused ->
                    log.atInfo().addKeyValue(TRANSFER_ID, id).log("Refused {} of {}, because of {}", asked, id, refused.reason());
                case LedgerAnswer.Wrong wrong ->
                    log.atWarn()
                            .addKeyValue(TRANSFER_ID, id)
                            .setCause(wrong.cause())
                            .log("Did not record {} of {}, and a repeat cannot help", asked, id);
            }
        }
    }

    // A wrong one can be anything, such as an email address, so it is not in the log.
    private String transferId() {
        return Require.isId(request.getClientId()) ? request.getClientId() : "not shown";
    }

    private void countUnanswered(UnansweredReason reason, boolean callerGone) {
        metrics.unanswered(callerGone ? UnansweredReason.CALLER_GONE : reason);
    }
}
