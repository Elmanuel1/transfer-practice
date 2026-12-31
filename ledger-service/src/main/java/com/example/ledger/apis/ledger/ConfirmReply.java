package com.example.ledger.apis.ledger;

import com.example.ledger.exception.UnansweredException;
import com.example.ledger.exception.UnansweredException.UnansweredReason;
import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.generated.ConfirmResponse;
import com.example.ledger.generated.ConfirmedRequest;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.models.ledger.LedgerResult;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/** Sends the answers of one call to confirm, also when some of its requests got none. */
@Slf4j
@RequiredArgsConstructor
final class ConfirmReply implements BiConsumer<@Nullable Void, @Nullable Throwable> {

    record Asked(RecordRequest request, CompletableFuture<LedgerResult> future) {

        /** Returns an answer also for a request that got none from the ledger. */
        LedgerResult result() {
            return future.handle((result, failure) -> {
                        if (failure == null) {
                            return result;
                        }
                        // The future wraps what a step of it threw.
                        Throwable cause = failure.getCause() == null ? failure : failure.getCause();
                        return cause instanceof WrongRequestException wrong ? new LedgerResult.WrongRequest(wrong) : new LedgerResult.Unanswered(cause);
                    })
                    .join();
        }
    }

    private final List<Asked> all;
    private final Context call;
    private final StreamObserver<ConfirmResponse> response;
    private final LedgerMetrics metrics;

    @Override
    public void accept(@Nullable Void nothing, @Nullable Throwable failureOfOne) {
        // Asked first, because gRPC cancels the call also when its answer is sent.
        boolean callerGone = call.isCancelled();
        try {
            ConfirmResponse.Builder answers = ConfirmResponse.newBuilder();
            all.forEach(asked -> answers.addRequests(ConfirmedRequest.newBuilder()
                    .setProduct(asked.request().getProduct())
                    .setClientId(asked.request().getClientId())
                    .setAnswer(AnswerMapper.toAnswer(asked.result()))));
            response.onNext(answers.build());
            response.onCompleted();
            all.forEach(asked -> metrics.confirmed(asked.request().getRequestCase(), asked.result(), callerGone));
        } catch (RuntimeException | Error broken) {
            // The future of the call would keep this to itself, and the caller would wait until its deadline.
            try {
                response.onError(new UnansweredException(UnansweredReason.FAILED));
            } finally {
                log.error("The answers of a call to confirm were not sent", broken);
                all.forEach(_ -> metrics.unanswered(callerGone ? UnansweredReason.CALLER_GONE : UnansweredReason.FAILED));
            }
        } finally {
            // Also when the answers did not reach the caller, because a request can be closed all the same. In a call that is
            // too large they are all the same, and one line is enough.
            all.stream()
                    .limit(all.size() > LedgerRequestMapper.MAX_TO_CONFIRM ? 1 : all.size())
                    .forEach(asked -> ResultLog.write(LedgerMetrics.CONFIRM, asked.request(), asked.result()));
        }
    }
}
