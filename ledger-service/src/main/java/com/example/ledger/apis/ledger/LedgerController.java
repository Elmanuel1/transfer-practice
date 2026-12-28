package com.example.ledger.apis.ledger;

import com.example.ledger.generated.ConfirmRequest;
import com.example.ledger.generated.ConfirmResponse;
import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.RecordResponse;
import com.example.ledger.models.ledger.LedgerQuestion;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class LedgerController extends LedgerGrpc.LedgerImplBase {

    private final LedgerQueue queue;
    private final LedgerMetrics metrics;
    private final LedgerRequestValidator validator;

    private static final Duration LAST_REPLIES = Duration.ofSeconds(5);

    // The writer only hands an answer over, so a slow caller does not slow the saving.
    private final SimpleAsyncTaskExecutor replies = new SimpleAsyncTaskExecutor("reply-");

    @PostConstruct
    void start() {
        replies.setVirtualThreads(true);
        replies.setTaskTerminationTimeout(LAST_REPLIES.toMillis());
    }

    @Override
    public void record(RecordRequest request, StreamObserver<RecordResponse> response) {
        CompletableFuture.completedFuture(request)
                .thenApply(validator::requireValid)
                .thenApply(LedgerRequestMapper::toRequest)
                .thenApply(LedgerQuestion.ToRecord::new)
                .thenCompose(queue::add)
                .whenCompleteAsync(new Reply(request, Context.current(), response, metrics), replies);
    }

    @Override
    public void confirm(ConfirmRequest request, StreamObserver<ConfirmResponse> response) {
        // Checked once, so that a call that is far too large costs one error and not one for each request.
        CompletableFuture<Void> checked =
                CompletableFuture.completedFuture(request).thenAccept(LedgerRequestMapper::requireNotTooMany);
        List<ConfirmReply.Asked> all = request.getRequestsList().stream()
                .map(asked -> new ConfirmReply.Asked(
                        asked.getRequest(),
                        checked.thenApply(_ -> validator.requireValid(asked)).thenApply(LedgerRequestMapper::toQuestion).thenCompose(queue::add)))
                .toList();
        CompletableFuture.allOf(all.stream().map(ConfirmReply.Asked::future).toArray(CompletableFuture[]::new))
                .whenCompleteAsync(new ConfirmReply(all, Context.current(), response, metrics), replies);
    }

    /** Waits a short time for the replies that are on their way. */
    @PreDestroy
    void close() {
        replies.close();
    }
}
