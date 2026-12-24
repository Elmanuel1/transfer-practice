package com.example.ledger.apis.ledger;

import com.example.ledger.exception.WrongRequestException;
import com.example.ledger.generated.RecordResponse;
import com.example.ledger.models.ledger.LedgerAnswer;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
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

    private static final Status NOT_SENT = Status.UNAVAILABLE.withDescription("No answer. Send the same request again");

    private final StreamObserver<RecordResponse> response;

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
            if (!(cause instanceof StatusRuntimeException)) {
                log.error("A call failed", failure);
            }
            response.onError(cause);
        } catch (RuntimeException | Error broken) {
            // The future of the call would keep this to itself, and the caller would wait until its deadline.
            try {
                response.onError(NOT_SENT.asRuntimeException());
            } finally {
                log.error("An answer was not sent", broken);
            }
        }
    }

    private void send(LedgerAnswer answer) {
        response.onNext(RecordResponse.newBuilder()
                .setAnswer(AnswerMapper.toAnswer(answer))
                .build());
        response.onCompleted();
    }
}
