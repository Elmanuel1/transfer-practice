package com.example.ledger.apis.ledger;

import com.example.ledger.generated.LedgerGrpc;
import com.example.ledger.generated.RecordRequest;
import com.example.ledger.generated.RecordResponse;
import com.example.ledger.models.ledger.LedgerQuestion;
import io.grpc.Context;
import io.grpc.stub.StreamObserver;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import lombok.RequiredArgsConstructor;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.stereotype.Controller;

@Controller
@RequiredArgsConstructor
class LedgerController extends LedgerGrpc.LedgerImplBase {

    private final LedgerQueue queue;
    private final LedgerMetrics metrics;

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
                .thenApply(LedgerRequestMapper::toRequest)
                .thenApply(LedgerQuestion.ToRecord::new)
                .thenCompose(queue::add)
                .whenCompleteAsync(new Reply(request, Context.current(), response, metrics), replies);
    }

    /** Waits a short time for the replies that are on their way. */
    @PreDestroy
    void close() {
        replies.close();
    }
}
