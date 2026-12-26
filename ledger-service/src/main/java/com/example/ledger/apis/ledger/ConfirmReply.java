package com.example.ledger.apis.ledger;

import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.generated.ConfirmResponse;
import com.example.ledger.generated.ConfirmedRequest;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.models.ledger.LedgerAnswer;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/** Sends the answers of one call to confirm. A request without an answer does not hide the answers of the others. */
@Slf4j
@RequiredArgsConstructor
final class ConfirmReply implements Runnable {

    record Asked(RecordRequest request, CompletableFuture<LedgerAnswer> answer) {}

    private final List<Asked> all;
    private final Context call;
    private final StreamObserver<ConfirmResponse> response;
    private final LedgerMetrics metrics;

    /** So that each request has an answer, also when it did not get one from the ledger. */
    static LedgerAnswer ofFailure(Throwable failure) {
        // The future wraps what a step of it threw.
        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
        return cause instanceof WrongRequestException wrong ? new LedgerAnswer.Wrong(wrong) : new LedgerAnswer.Unanswered(cause);
    }

    @Override
    public void run() {
        // Asked first, because gRPC cancels the call also when its answer is sent.
        boolean callerGone = call.isCancelled();
        try {
            ConfirmResponse.Builder answers = ConfirmResponse.newBuilder();
            all.forEach(asked -> answers.addRequests(ConfirmedRequest.newBuilder()
                    .setProduct(asked.request().getProduct())
                    .setClientId(asked.request().getClientId())
                    .setAnswer(AnswerMapper.toAnswer(asked.answer().join()))));
            response.onNext(answers.build());
            response.onCompleted();
            all.forEach(asked -> metrics.confirmed(asked.request().getRequestCase(), asked.answer().join(), callerGone));
        } catch (RuntimeException | Error broken) {
            // The future of the call would keep this to itself, and the caller would wait until its deadline.
            try {
                response.onError(new UnansweredException(UnansweredReason.FAILED));
            } finally {
                log.error("The answers of a call to confirm were not sent", broken);
                all.forEach(_ -> metrics.unanswered(UnansweredReason.FAILED));
            }
        } finally {
            // Also when the answers did not reach the caller, because a request can be closed all the same.
            all.forEach(asked -> AnswerLog.write(asked.request(), asked.answer().join()));
        }
    }
}
